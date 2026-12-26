#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""离线单元测试：不消耗 Gemini 配额、不访问网络。"""

import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from urllib.error import HTTPError

sys.path.insert(0, str(Path(__file__).resolve().parent))

import gemini_tagger as gt
import site_filter as sf
import tag_filter as tf


class _FakeResponse:
    def __init__(self, body, status=200, headers=None):
        self._body = body.encode("utf-8")
        self.headers = headers or {}
        self.status = status

    def read(self):
        return self._body

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


class _FakeOpener:
    def __init__(self, response=None, error=None):
        self.response = response
        self.error = error
        self.last_request = None

    def open(self, req, timeout=None):
        self.last_request = req
        if self.error:
            raise self.error
        return self.response


class TaggingPipelineTest(unittest.TestCase):
    def setUp(self):
        self.vocab = gt.load_vocab()
        self.tmp = tempfile.TemporaryDirectory()
        self.db = str(Path(self.tmp.name) / "tags.sqlite")
        self.sample = [
            {
                "tmdb_id": "603", "media_type": "movie", "title": "盗梦空间", "year": "2010",
                "genres": ["科幻", "悬疑"], "keywords": ["梦境", "反转"],
                "overview": "潜入梦境植入意念的高概念科幻片。", "vote_average": 8.4,
            },
            {
                "tmdb_id": "1399", "media_type": "tv", "title": "权力的游戏", "year": "2011",
                "genres": ["奇幻", "战争"], "keywords": ["权谋"],
                "overview": "家族争夺铁王座。", "vote_average": 8.4,
            },
        ]

    def tearDown(self):
        self.tmp.cleanup()

    def test_build_prompt_contains_vocab_and_compact_fields(self):
        system, user = gt.build_prompt(self.sample, self.vocab)
        self.assertIn("受控词表", system)
        self.assertIn("成人内容疑似", system)
        self.assertIn("盗梦空间", user)
        self.assertNotIn("潜入梦境植入意念的高概念科幻片。", user[:50])  # 结构为 JSON 数组
        self.assertEqual(len(json.loads(user)), 2)

    def test_parse_response_valid_and_invalid(self):
        good = {
            "items": [
                {
                    "tmdb_id": "603", "media_type": "movie",
                    "tags": {"format": ["电影"], "genre": ["科幻", "悬疑"], "mood": ["烧脑反转"],
                             "audience": ["青少年"], "quality": ["高口碑"], "risk": ["无风险"]},
                }
            ]
        }
        valid, fails = gt.parse_response(json.dumps(good, ensure_ascii=False), self.sample, self.vocab)
        self.assertEqual(len(valid), 1)
        self.assertEqual(set(fails), {("1399", "tv")})

        bad = {
            "items": [
                {
                    "tmdb_id": "603", "media_type": "movie",
                    "tags": {"format": ["电影", "剧集"], "genre": ["自造词"], "mood": [],
                             "audience": ["全年龄"], "quality": ["一般"], "risk": ["无风险"]},
                }
            ]
        }
        valid, fails = gt.parse_response(json.dumps(bad, ensure_ascii=False), self.sample, self.vocab)
        self.assertEqual(valid, {})
        self.assertIn("词表外值", fails[("603", "movie")])
        self.assertIn("超过 max", fails[("603", "movie")])

        valid, fails = gt.parse_response("```json\nnot json", self.sample, self.vocab)
        self.assertEqual(valid, {})
        self.assertIn("__batch__", fails)

    def test_rate_limiter_formula(self):
        limiter = gt.RateLimiter(safe_rpm=4, min_interval=3.0)
        self.assertAlmostEqual(limiter.base_delay, 15.0)

    def test_429_transient_vs_quota_exhausted(self):
        body = json.dumps({"error": {"message": "Rate limit exceeded", "details": [
            {"@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": "20s"}
        ]}}).encode()
        err = HTTPError("url", 429, "Too Many Requests", {}, io.BytesIO(body))
        client = gt.GeminiClient("fake-key", opener=_FakeOpener(error=err))
        with self.assertRaises(gt.TransientRateLimit) as ctx:
            client.call("sys", "user")
        self.assertEqual(ctx.exception.delay, 20.0)

        body2 = json.dumps({"error": {"message": "Generate requests per day limit exceeded on Free Tier"}}).encode()
        err2 = HTTPError("url", 429, "Too Many Requests", {}, io.BytesIO(body2))
        client2 = gt.GeminiClient("fake-key", opener=_FakeOpener(error=err2))
        with self.assertRaises(gt.QuotaExhausted):
            client2.call("sys", "user")

    def test_client_uses_api_key_header(self):
        ok = _FakeResponse(json.dumps({"candidates": [
            {"content": {"parts": [{"text": '{"items":[]}'}]}}
        ]}))
        opener = _FakeOpener(response=ok)
        client = gt.GeminiClient("fake-key", opener=opener)
        self.assertEqual(client.call("sys", "user"), '{"items":[]}')
        self.assertEqual(opener.last_request.get_header("X-goog-api-key"), "fake-key")
        self.assertNotIn("fake-key", opener.last_request.full_url)

    def test_store_versioning_and_resume(self):
        store = gt.TaggerStore(self.db)
        store.ingest(self.sample, "v1")
        self.assertEqual(len(store.pending("v1", 10)), 2)
        self.assertEqual(store.ingest(self.sample, "v1"), 0)
        store.save_success("v1", {("603", "movie"): {"format": ["电影"], "risk": ["无风险"]}})
        self.assertEqual(len(store.pending("v1", 10)), 1)
        self.assertEqual(store.stats("v1")["counts"]["done"], 1)
        store.save_retry("v1", [("1399", "tv")], "漏项", max_attempts=3)
        self.assertEqual(store.pending("v1", 10)[0]["status"], "retry")
        store.ingest(self.sample, "v2")
        self.assertEqual(len(store.pending("v2", 10)), 2)
        out = str(Path(self.tmp.name) / "tags.json")
        self.assertEqual(store.export("v1", out), 1)
        store.close()

    def test_mock_end_to_end(self):
        store = gt.TaggerStore(self.db)
        store.ingest(self.sample, self.vocab["version"])
        store.close()
        code = gt.main([
            "--db", self.db, "tag", "--mock", "--batch-size", "2",
            "--min-interval", "0", "--safe-rpm", "1000", "--max-requests", "1",
        ])
        self.assertEqual(code, 0)
        out = str(Path(self.tmp.name) / "export.json")
        gt.main(["--db", self.db, "export", "--output", out])
        data = json.loads(Path(out).read_text(encoding="utf-8"))
        self.assertEqual(data["count"], 2)
        self.assertTrue(all(x["source"] == "mock" for x in data["items"]))


class FilterRulesTest(unittest.TestCase):
    def test_site_filter_rules_and_report(self):
        rules = {
            "remove_keys": ["版本信息"],
            "remove_name_keywords": ["广告"],
            "remove_api_keywords": ["bad_api"],
            "allow_types": ["3"],
            "strip_jar": True,
            "rewrite_api": {"./js/drpy2.min.js": "./lib/drpy2.min.js"},
            "dedupe_by": "name",
        }
        sites = [
            {"key": "版本信息", "name": "版本", "type": "3"},
            {"key": "ad", "name": "测试广告源", "type": "3"},
            {"key": "bad", "name": "坏源", "api": "bad_api", "type": "3"},
            {"key": "t1", "name": "本地重复", "type": "3"},
            {"key": "t2", "name": "新源", "type": "3", "api": "./js/drpy2.min.js", "jar": "x.jar"},
            {"key": "t3", "name": "非点播", "type": "0"},
        ]
        kept, report = sf.filter_sites(sites, [{"key": "base", "name": "本地重复"}], rules)
        self.assertEqual([s["key"] for s in kept], ["t2"])
        self.assertEqual(kept[0]["api"], "./lib/drpy2.min.js")
        self.assertNotIn("jar", kept[0])
        self.assertEqual(len(report["removed"]), 4)
        self.assertEqual(len(report["deduped"]), 1)
        self.assertEqual(report["rewritten"], 1)

    def test_tag_filter_and_regex(self):
        rules = tf.load_rules()
        items = [
            {"tmdb_id": "1", "title": "正常电影", "tags": {
                "format": ["电影"], "genre": ["科幻"], "mood": ["烧脑反转"],
                "audience": ["全年龄"], "quality": ["高口碑"], "risk": ["无风险"]}},
            {"tmdb_id": "2", "title": "限制级示例", "tags": {
                "format": ["电影"], "genre": ["爱情"], "mood": ["其他"],
                "audience": ["成人向"], "quality": ["一般"], "risk": ["成人内容疑似"]}},
        ]
        kept, blocked = tf.filter_tagged(items, rules)
        self.assertEqual([i["tmdb_id"] for i in kept], ["1"])
        self.assertEqual([i["tmdb_id"] for i in blocked], ["2"])
        regex = tf.build_tvbox_regex(blocked)
        self.assertEqual(regex[0]["regex"], ["限制级示例"])


if __name__ == "__main__":
    unittest.main()
