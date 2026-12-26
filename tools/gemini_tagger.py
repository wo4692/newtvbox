#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""TVBox 内容语义打标流水线（Gemini 免费层）。

设计目标（按免费层配额约束）：
  * TMDB 兜底元数据，Gemini 只做「文本分类 + 语义打标」，不做百科查询。
  * 10~20 条打包成 1 次请求（默认 15 条），系统提示词只发一次，压缩 RPD/Token。
  * 固定受控词表（tag_vocab.json），禁止模型自造词，便于后续筛选与权重计算。
  * 按 (tmdb_id, media_type, tag_schema_version) 版本化落库 SQLite，支持断点续跑。
  * 校验返回完整性 + 词表合法性，残缺条目退回 retry 队列。
  * 分批 + 带抖动限速，429 指数退避，RPD 耗尽直接停跑并保存游标。

用法：
  export GEMINI_API_KEY=...            # 密钥只从环境变量读取，绝不写入仓库
  python tools/gemini_tagger.py ingest --input catalog.json
  python tools/gemini_tagger.py tag --batch-size 15 --safe-rpm 8 --max-requests 40
  python tools/gemini_tagger.py stats
  python tools/gemini_tagger.py export --output tags.json

无配额 / 离线验证：
  python tools/gemini_tagger.py tag --mock     # 使用确定性规则模拟 Gemini 返回
"""

import argparse
import hashlib
import json
import os
import random
import re
import sqlite3
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
DEFAULT_VOCAB = BASE_DIR / "tag_vocab.json"
DEFAULT_DB = BASE_DIR / "tags.sqlite"
GEMINI_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
TMDB_ENDPOINT = "https://api.themoviedb.org/3"


class ApiError(Exception):
    """不可重试的 API 错误。"""


class TransientRateLimit(Exception):
    """瞬时限流，可退避重试。"""

    def __init__(self, delay, message=""):
        super().__init__(message)
        self.delay = max(1.0, float(delay))


class QuotaExhausted(Exception):
    """当日 RPD 配额耗尽，应保存断点并退出，等次日重置。"""


def now_iso():
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def load_vocab(path=DEFAULT_VOCAB):
    with open(path, "r", encoding="utf-8") as f:
        vocab = json.load(f)
    if not vocab.get("version") or not vocab.get("categories"):
        raise ValueError("词表缺少 version 或 categories")
    return vocab


def _as_list(value):
    if value is None:
        return []
    if isinstance(value, str):
        return [x.strip() for x in re.split(r"[,，/|、]", value) if x.strip()]
    if isinstance(value, (list, tuple)):
        out = []
        for v in value:
            if isinstance(v, dict):
                v = v.get("name") or v.get("title") or v.get("value")
            if v is not None and str(v).strip():
                out.append(str(v).strip())
        return out
    return []


def normalize_item(raw):
    """把 TMDB 详情 / 自定义 JSON 统一成打标输入结构。"""
    tmdb_id = raw.get("tmdb_id") or raw.get("id")
    media_type = str(raw.get("media_type") or raw.get("type") or "movie").lower()
    if media_type in ("tv", "series", "剧集"):
        media_type = "tv"
    elif media_type in ("movie", "电影"):
        media_type = "movie"
    title = raw.get("title") or raw.get("name") or raw.get("original_title") or ""
    date = raw.get("release_date") or raw.get("first_air_date") or raw.get("year") or ""
    year = str(date)[:4] if date else ""
    item = {
        "tmdb_id": str(tmdb_id) if tmdb_id is not None else "",
        "media_type": media_type,
        "title": str(title).strip(),
        "year": year,
        "genres": _as_list(raw.get("genres")),
        "keywords": _as_list(raw.get("keywords")),
        "overview": str(raw.get("overview") or "").strip(),
        "overview_en": str(raw.get("overview_en") or "").strip(),
        "tagline": str(raw.get("tagline") or "").strip(),
        "vote_average": raw.get("vote_average"),
    }
    if not item["title"]:
        raise ValueError("条目缺少 title/name")
    return item


def compact_item(item):
    """只保留分类必需字段，压缩输入 Token；中文简介过短时回退英文简介/tagline。"""
    overview = item.get("overview") or ""
    if len(overview) < 20:
        overview = overview or (item.get("overview_en") or "")
        tagline = item.get("tagline") or ""
        if tagline and tagline not in overview:
            overview = (overview + " / " + tagline).strip(" /")
    compact = {
        "tmdb_id": item["tmdb_id"],
        "media_type": item["media_type"],
        "title": item["title"][:120],
        "year": item.get("year", ""),
        "genres": _as_list(item.get("genres"))[:8],
        "keywords": _as_list(item.get("keywords"))[:12],
        "overview": overview[:240],
    }
    if item.get("vote_average") is not None:
        try:
            compact["rating"] = round(float(item["vote_average"]), 1)
        except (TypeError, ValueError):
            pass
    return compact


def build_prompt(batch, vocab):
    """生成系统提示词与用户提示词。词表随系统提示词每批只发一次。"""
    vocab_spec = {
        cat: {"max": spec["max"], "values": spec["values"]}
        for cat, spec in vocab["categories"].items()
    }
    system = (
        "你是 TVBox 影视内容筛选器的语义打标引擎。\n"
        "任务：仅根据给定元数据做文本分类与打标，不要查询外部知识，不要补全剧情，不要编造年份或评分。\n"
        "严格规则：\n"
        "1. 只能使用下列受控词表中的枚举值，禁止自造词、近义词或同义词。\n"
        "2. 每个类别按 max 限制输出数量；format/audience/quality/risk 必填且各 1 个；genre/mood 按需输出。\n"
        "3. risk 用于筛选风险提示：含成人暗示填「成人内容疑似」，纯引流/广告标题填「广告引流疑似」，"
        "夸张标题党填「标题党疑似」，正常内容填「无风险」。\n"
        "4. 原文信息不足时按保守原则选「其他」或「无风险」，不要臆测。\n"
        "5. 只输出 JSON，不要 Markdown 代码块或解释文字。\n"
        "受控词表：\n" + json.dumps(vocab_spec, ensure_ascii=False, separators=(",", ":")) + "\n"
        "输出格式：\n"
        '{"items":[{"tmdb_id":"<原样回填>","media_type":"<原样回填>",'
        '"tags":{"format":["电影"],"genre":["动作"],"mood":["热血燃向"],'
        '"audience":["青少年"],"quality":["一般"],"risk":["无风险"]}}]}\n'
        "items 必须与输入条目一一对应，不得漏项、串 ID 或重复。"
    )
    user = json.dumps([compact_item(i) for i in batch], ensure_ascii=False, separators=(",", ":"))
    return system, user


def parse_response(response_text, batch, vocab):
    """解析并校验 Gemini 返回：ID 完整性 + 词表合法性 + 基数约束。"""
    text = response_text.strip()
    if text.startswith("```"):
        text = re.sub(r"^```[a-zA-Z]*\s*|\s*```$", "", text).strip()
    try:
        payload = json.loads(text)
    except json.JSONDecodeError as exc:
        return {}, {"__batch__": "JSON 解析失败: " + str(exc)}
    if isinstance(payload, dict):
        rows = payload.get("items", payload.get("results", []))
    elif isinstance(payload, list):
        rows = payload
    else:
        return {}, {"__batch__": "返回结构不是对象/数组"}

    expected = {(str(i["tmdb_id"]), i["media_type"]) for i in batch}
    valid = {}
    failures = {}
    categories = vocab["categories"]
    for row in rows:
        if not isinstance(row, dict):
            failures["__batch__"] = "存在非对象条目"
            continue
        key = (str(row.get("tmdb_id", "")), str(row.get("media_type", "")))
        if key not in expected:
            failures["__batch__"] = "返回未知 tmdb_id/media_type: %r" % (key,)
            continue
        if key in valid:
            failures["__batch__"] = "重复返回: %r" % (key,)
            continue
        tags = row.get("tags")
        if not isinstance(tags, dict):
            failures[key] = "tags 不是对象"
            continue
        cleaned = {}
        bad = []
        for cat, spec in categories.items():
            values = _as_list(tags.get(cat))
            allowed = set(spec["values"])
            unknown = [v for v in values if v not in allowed]
            if unknown:
                bad.append("%s 含词表外值 %s" % (cat, unknown))
            if len(values) > spec["max"]:
                bad.append("%s 超过 max=%s" % (cat, spec["max"]))
            if spec["max"] == 1 and not values:
                bad.append("%s 缺失" % cat)
            cleaned[cat] = values[: spec["max"]]
        if bad:
            failures[key] = "; ".join(bad)
        else:
            valid[key] = cleaned

    for key in expected - set(valid) - set(failures):
        failures[key] = "漏项"
    return valid, failures


class GeminiClient:
    """Gemini generateContent 客户端：密钥走请求头，429 区分瞬时限流与 RPD 耗尽。"""

    def __init__(self, api_key, model="gemini-3.5-flash-lite", timeout=45, opener=None):
        if not api_key:
            raise ApiError("缺少 GEMINI_API_KEY 环境变量")
        self.api_key = api_key
        self.model = model
        self.timeout = timeout
        self.opener = opener or urllib.request.build_opener()

    def call(self, system, user):
        url = GEMINI_ENDPOINT.format(model=urllib.parse.quote(self.model, safe=""))
        body = {
            "systemInstruction": {"parts": [{"text": system}]},
            "contents": [{"role": "user", "parts": [{"text": user}]}],
            "generationConfig": {
                "temperature": 0.1,
                "responseMimeType": "application/json",
                "maxOutputTokens": 4096,
            },
        }
        req = urllib.request.Request(
            url,
            data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
            headers={"Content-Type": "application/json", "x-goog-api-key": self.api_key},
            method="POST",
        )
        try:
            with self.opener.open(req, timeout=self.timeout) as resp:
                payload = json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            try:
                err = json.loads(raw).get("error", {})
            except json.JSONDecodeError:
                err = {}
            message = err.get("message") or raw[:300]
            if exc.code == 429:
                delay = self._retry_delay(exc.headers, err)
                if delay >= 600 or "per day" in message.lower() or "rpd" in message.lower():
                    raise QuotaExhausted("当日免费层配额耗尽：%s" % message)
                raise TransientRateLimit(delay, message)
            if exc.code in (500, 502, 503, 504):
                raise TransientRateLimit(15.0, message)
            raise ApiError("HTTP %s: %s" % (exc.code, message))
        except urllib.error.URLError as exc:
            raise TransientRateLimit(15.0, "网络错误: %s" % exc.reason)

        candidates = payload.get("candidates") or []
        parts = (candidates[0].get("content", {}).get("parts") or []) if candidates else []
        text = "".join(p.get("text", "") for p in parts)
        if not text:
            raise ApiError("Gemini 返回空内容: " + json.dumps(payload, ensure_ascii=False)[:300])
        return text

    @staticmethod
    def _retry_delay(headers, err):
        retry_after = headers.get("Retry-After") if headers else None
        if retry_after:
            try:
                return float(retry_after)
            except ValueError:
                pass
        for detail in err.get("details", []):
            if detail.get("@type", "").endswith("RetryInfo") and detail.get("retryDelay"):
                raw = str(detail["retryDelay"]).rstrip("s")
                try:
                    return float(raw)
                except ValueError:
                    pass
        return 15.0


class RateLimiter:
    """分批 + 带抖动间隔：base = max(min_interval, 60 / safe_rpm)，抖动 ±15%。"""

    def __init__(self, safe_rpm=8.0, min_interval=3.0, jitter=0.15):
        self.base_delay = max(min_interval, 60.0 / max(0.1, safe_rpm))
        self.jitter = jitter
        self.last_call = 0.0

    def wait(self):
        if self.last_call:
            delay = self.base_delay * random.uniform(1 - self.jitter, 1 + self.jitter)
            elapsed = time.monotonic() - self.last_call
            if elapsed < delay:
                time.sleep(delay - elapsed)
        self.last_call = time.monotonic()


class TMDbEnricher:
    """可选 TMDB 元数据兜底；中文简介过短时回退英文简介/tagline/keywords。"""

    def __init__(self, api_key, timeout=20):
        if not api_key:
            raise ApiError("缺少 TMDB_API_KEY 环境变量")
        self.api_key = api_key
        self.timeout = timeout
        self._cache = {}

    def _get(self, path, params=None):
        params = dict(params or {})
        params["api_key"] = self.api_key
        url = TMDB_ENDPOINT + path + "?" + urllib.parse.urlencode(params)
        req = urllib.request.Request(url, headers={"Accept": "application/json"})
        with urllib.request.urlopen(req, timeout=self.timeout) as resp:
            return json.loads(resp.read().decode("utf-8"))

    def enrich(self, item):
        tmdb_id = item.get("tmdb_id")
        media_type = item.get("media_type", "movie")
        if not tmdb_id:
            data = self._get("/search/multi", {"query": item["title"], "language": "zh-CN"})
            hits = [h for h in data.get("results", []) if h.get("media_type") in ("movie", "tv")]
            if not hits:
                return None
            hit = hits[0]
            tmdb_id = hit["id"]
            media_type = hit["media_type"]
        cache_key = (str(tmdb_id), media_type)
        if cache_key in self._cache:
            detail = self._cache[cache_key]
        else:
            detail = self._get(
                "/%s/%s" % (media_type, tmdb_id),
                {"language": "zh-CN", "append_to_response": "keywords"},
            )
            self._cache[cache_key] = detail
            time.sleep(0.25)
        merged = dict(item)
        merged["tmdb_id"] = str(tmdb_id)
        merged["media_type"] = media_type
        merged["title"] = detail.get("title") or detail.get("name") or item["title"]
        merged["year"] = str(
            (detail.get("release_date") or detail.get("first_air_date") or "")[:4]
        )
        merged["genres"] = _as_list(detail.get("genres"))
        if not merged["keywords"]:
            kw = detail.get("keywords", {})
            merged["keywords"] = _as_list(kw.get("results") or kw.get("keywords"))
        zh = (detail.get("overview") or "").strip()
        merged["overview"] = zh
        merged["tagline"] = (detail.get("tagline") or "").strip()
        if merged["vote_average"] is None:
            merged["vote_average"] = detail.get("vote_average")
        if len(zh) < 20:
            try:
                en = self._get(
                    "/%s/%s" % (media_type, tmdb_id),
                    {"language": "en-US", "append_to_response": "keywords"},
                )
                merged["overview_en"] = (en.get("overview") or "").strip()
                merged["tagline_en"] = (en.get("tagline") or "").strip()
                if not merged["keywords"]:
                    kw = en.get("keywords", {})
                    merged["keywords"] = _as_list(kw.get("results") or kw.get("keywords"))
            except Exception:
                pass
        return normalize_item(merged)


class TaggerStore:
    """版本化 SQLite 存储：按 (tmdb_id, media_type, tag_schema_version) 落库。"""

    def __init__(self, db_path=DEFAULT_DB):
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self.conn = sqlite3.connect(str(self.db_path))
        self.conn.row_factory = sqlite3.Row
        self.conn.execute(
            """
            CREATE TABLE IF NOT EXISTS tags (
                tmdb_id TEXT NOT NULL,
                media_type TEXT NOT NULL,
                tag_schema_version TEXT NOT NULL,
                title TEXT NOT NULL,
                year TEXT,
                meta_json TEXT,
                status TEXT NOT NULL DEFAULT 'pending',
                tags_json TEXT,
                attempts INTEGER NOT NULL DEFAULT 0,
                error TEXT,
                source TEXT,
                updated_at TEXT NOT NULL,
                PRIMARY KEY (tmdb_id, media_type, tag_schema_version)
            )
            """
        )
        self.conn.execute(
            "CREATE INDEX IF NOT EXISTS idx_tags_status ON tags(tag_schema_version, status, updated_at)"
        )
        self.conn.commit()

    def close(self):
        self.conn.close()

    def ingest(self, items, version):
        ts = now_iso()
        added = 0
        with self.conn:
            for item in items:
                cur = self.conn.execute(
                    """
                    INSERT OR IGNORE INTO tags
                        (tmdb_id, media_type, tag_schema_version, title, year, meta_json, status, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, 'pending', ?)
                    """,
                    (
                        item["tmdb_id"], item["media_type"], version,
                        item["title"], item.get("year", ""),
                        json.dumps(compact_item(item), ensure_ascii=False, separators=(",", ":")),
                        ts,
                    ),
                )
                added += cur.rowcount
        return added

    def pending(self, version, limit, max_attempts=3):
        rows = self.conn.execute(
            """
            SELECT * FROM tags
            WHERE tag_schema_version = ? AND status IN ('pending', 'retry') AND attempts < ?
            ORDER BY updated_at, tmdb_id LIMIT ?
            """,
            (version, max_attempts, limit),
        ).fetchall()
        return [dict(r) for r in rows]

    def save_success(self, version, valid, source="gemini"):
        ts = now_iso()
        with self.conn:
            for (tmdb_id, media_type), tags in valid.items():
                self.conn.execute(
                    """
                    UPDATE tags SET status='done', tags_json=?, attempts=attempts+1,
                                    error=NULL, source=?, updated_at=?
                    WHERE tmdb_id=? AND media_type=? AND tag_schema_version=?
                    """,
                    (json.dumps(tags, ensure_ascii=False, separators=(",", ":")), source, ts,
                     tmdb_id, media_type, version),
                )

    def save_retry(self, version, keys, reason, max_attempts=3):
        ts = now_iso()
        with self.conn:
            for tmdb_id, media_type in keys:
                self.conn.execute(
                    """
                    UPDATE tags SET status=CASE WHEN attempts+1 >= ? THEN 'failed' ELSE 'retry' END,
                                    attempts=attempts+1, error=?, updated_at=?
                    WHERE tmdb_id=? AND media_type=? AND tag_schema_version=?
                    """,
                    (max_attempts, reason[:400], ts, tmdb_id, media_type, version),
                )

    def stats(self, version):
        counts = {}
        for row in self.conn.execute(
            "SELECT status, COUNT(*) AS n FROM tags WHERE tag_schema_version=? GROUP BY status",
            (version,),
        ):
            counts[row["status"]] = row["n"]
        dist = {}
        for row in self.conn.execute(
            "SELECT tags_json FROM tags WHERE tag_schema_version=? AND status='done'", (version,)
        ):
            for cat, values in json.loads(row["tags_json"]).items():
                for v in values:
                    dist.setdefault(cat, {})
                    dist[cat][v] = dist[cat].get(v, 0) + 1
        return {"version": version, "counts": counts, "distribution": dist}

    def export(self, version, output, source_note=""):
        items = []
        for row in self.conn.execute(
            """
            SELECT tmdb_id, media_type, title, year, tags_json, source, updated_at
            FROM tags WHERE tag_schema_version=? AND status='done'
            ORDER BY tmdb_id, media_type
            """,
            (version,),
        ):
            items.append(
                {
                    "tmdb_id": row["tmdb_id"],
                    "media_type": row["media_type"],
                    "title": row["title"],
                    "year": row["year"],
                    "tags": json.loads(row["tags_json"]),
                    "source": row["source"],
                    "updated_at": row["updated_at"],
                }
            )
        payload = {
            "tag_schema_version": version,
            "generated_at": now_iso(),
            "note": source_note,
            "count": len(items),
            "items": items,
        }
        Path(output).write_text(
            json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        return len(items)


def mock_response(batch, vocab):
    """离线确定性模拟：仅用于无配额时验证流水线，不调用 Gemini。"""
    items = []
    for item in batch:
        text = " ".join(
            [item["title"]] + _as_list(item["genres"]) + _as_list(item["keywords"]) + [item.get("overview", "")]
        )
        genres = _as_list(item["genres"])
        pick_genre = [g for g in genres if g in vocab["categories"]["genre"]["values"]][:3]
        if "儿童" in text or "动画" in text:
            audience, mood = "儿童友好", "轻松搞笑"
        elif "成人" in text or "情色" in text:
            audience, mood = "成人向", "其他"
        elif "悬疑" in text or "犯罪" in text:
            audience, mood = "青少年", "烧脑反转"
        else:
            audience, mood = "全年龄", "温情治愈"
        risk = "成人内容疑似" if audience == "成人向" else "无风险"
        quality = "高口碑" if (item.get("vote_average") or 0) >= 8 else "一般"
        items.append(
            {
                "tmdb_id": item["tmdb_id"],
                "media_type": item["media_type"],
                "tags": {
                    "format": ["电影" if item["media_type"] == "movie" else "剧集"],
                    "genre": pick_genre or ["其他"],
                    "mood": [mood],
                    "audience": [audience],
                    "quality": [quality],
                    "risk": [risk],
                },
            }
        )
    return json.dumps({"items": items}, ensure_ascii=False)


def load_catalog(path):
    text = Path(path).read_text(encoding="utf-8").strip()
    if not text:
        return []
    if text.startswith("["):
        raw = json.loads(text)
    elif "\n" in text and not text.startswith("{"):
        raw = [json.loads(line) for line in text.splitlines() if line.strip()]
    else:
        data = json.loads(text)
        raw = data.get("items", data.get("results", [])) if isinstance(data, dict) else data
    return [normalize_item(x) for x in raw if isinstance(x, dict)]


def run_tag(args, vocab):
    version = args.version or vocab["version"]
    store = TaggerStore(args.db)
    limiter = RateLimiter(safe_rpm=args.safe_rpm, min_interval=args.min_interval)
    source = "mock" if args.mock else "gemini"
    client = None if args.mock else GeminiClient(
        os.environ.get("GEMINI_API_KEY", "").strip(),
        model=args.model or vocab.get("model_default", "gemini-3.5-flash-lite"),
        timeout=args.timeout,
    )
    if args.mock:
        print("⚠️  --mock 模式：仅验证流水线，不调用 Gemini API", file=sys.stderr)

    requests_used = 0
    quota_stop = False
    while requests_used < args.max_requests:
        batch_rows = store.pending(version, args.batch_size, max_attempts=args.max_attempts)
        if not batch_rows:
            break
        batch = []
        for r in batch_rows:
            meta = json.loads(r["meta_json"]) if r.get("meta_json") else {}
            batch.append(
                normalize_item(
                    {
                        "tmdb_id": r["tmdb_id"],
                        "media_type": r["media_type"],
                        "title": r["title"],
                        "year": r["year"],
                        **meta,
                    }
                )
            )
        # 分类所需元数据不足时跳过（需重新 ingest 完整元数据）
        if all(not b["genres"] and not b["keywords"] and not b["overview"] for b in batch):
            print("⚠️  库中缺少元数据，请重新 ingest 带 TMDB 元数据的 catalog 后打标", file=sys.stderr)
            break

        system, user = build_prompt(batch, vocab)
        for attempt in range(1, 4):
            try:
                limiter.wait()
                if client:
                    response_text = client.call(system, user)
                else:
                    response_text = mock_response(batch, vocab)
                requests_used += 1
                valid, failures = parse_response(response_text, batch, vocab)
                if valid:
                    store.save_success(version, valid, source=source)
                if failures:
                    reason = "; ".join("%s: %s" % (k, v) for k, v in list(failures.items())[:5])
                    store.save_retry(version, list(failures.keys()), reason, args.max_attempts)
                print(
                    "[%02d] 批次 %d 条 → 成功 %d / 校验失败 %d"
                    % (requests_used, len(batch), len(valid), len(failures)),
                    flush=True,
                )
                break
            except TransientRateLimit as exc:
                print("⏳ 瞬时限流，退避 %.0fs（第 %d 次）: %s" % (exc.delay, attempt, exc), file=sys.stderr)
                if attempt == 3:
                    store.save_retry(
                        version,
                        [(b["tmdb_id"], b["media_type"]) for b in batch],
                        "限流重试耗尽: " + str(exc),
                        args.max_attempts,
                    )
                else:
                    time.sleep(exc.delay)
            except QuotaExhausted as exc:
                print("🛑 %s；已保存断点，待次日重置后继续" % exc, file=sys.stderr)
                quota_stop = True
                break
            except ApiError as exc:
                print("❌ API 错误: %s" % exc, file=sys.stderr)
                store.close()
                return 2
        if quota_stop:
            break

    stats = store.stats(version)
    print("📊 状态汇总:", json.dumps(stats["counts"], ensure_ascii=False))
    store.close()
    return 0


def build_parser():
    p = argparse.ArgumentParser(description="TVBox Gemini 语义打标与筛选工具")
    p.add_argument("--vocab", default=str(DEFAULT_VOCAB), help="受控词表路径")
    p.add_argument("--db", default=str(DEFAULT_DB), help="SQLite 状态库路径（也可放在子命令后）")
    sub = p.add_subparsers(dest="cmd", required=True)

    def add_db(sp):
        sp.add_argument("--db", default=argparse.SUPPRESS, help="SQLite 状态库路径")

    pi = sub.add_parser("ingest", help="导入待打标条目（JSON/JSONL）")
    add_db(pi)
    pi.add_argument("--input", required=True)
    pi.add_argument("--version", help="标签体系版本，默认取词表 version")
    pi.add_argument("--tmdb", action="store_true", help="用 TMDB_API_KEY 补全元数据")
    pi.add_argument("--limit", type=int, default=0, help="最多导入条数，0 表示全部")

    pt = sub.add_parser("tag", help="调用 Gemini 批量打标（支持断点续跑）")
    add_db(pt)
    pt.add_argument("--version", help="标签体系版本")
    pt.add_argument("--batch-size", type=int, default=15, help="每批条数，建议 10~20")
    pt.add_argument("--safe-rpm", type=float, default=8.0, help="保守 RPM，用于计算基础间隔")
    pt.add_argument("--min-interval", type=float, default=3.0, help="最小请求间隔秒")
    pt.add_argument("--max-requests", type=int, default=40, help="本次最多消耗的请求数")
    pt.add_argument("--max-attempts", type=int, default=3, help="单条最大重试次数")
    pt.add_argument("--model", help="Gemini 模型名，默认取词表 model_default")
    pt.add_argument("--timeout", type=int, default=45)
    pt.add_argument("--mock", action="store_true", help="离线模拟，不消耗 Gemini 配额")

    ps = sub.add_parser("stats", help="查看落库状态与标签分布")
    add_db(ps)
    ps.add_argument("--version")

    pe = sub.add_parser("export", help="导出已打标结果供筛选器使用")
    add_db(pe)
    pe.add_argument("--output", required=True)
    pe.add_argument("--version")

    pv = sub.add_parser("show-vocab", help="打印当前受控词表")
    return p


def main(argv=None):
    args = build_parser().parse_args(argv)
    vocab = load_vocab(args.vocab)
    version = getattr(args, "version", None) or vocab["version"]

    if args.cmd == "show-vocab":
        print(json.dumps(vocab, ensure_ascii=False, indent=2))
        return 0
    if args.cmd == "ingest":
        items = load_catalog(args.input)
        if args.limit:
            items = items[: args.limit]
        if args.tmdb:
            enricher = TMDbEnricher(os.environ.get("TMDB_API_KEY", "").strip())
            enriched = []
            for item in items:
                try:
                    out = enricher.enrich(item)
                    if out:
                        enriched.append(out)
                except Exception as exc:
                    print("⚠️  TMDB 补全失败 %s: %s" % (item["title"], exc), file=sys.stderr)
            items = enriched
        store = TaggerStore(args.db)
        added = store.ingest(items, version)
        store.close()
        print("✅ 导入 %d 条，新增待打标 %d 条（version=%s）" % (len(items), added, version))
        return 0
    if args.cmd == "tag":
        return run_tag(args, vocab)
    if args.cmd == "stats":
        store = TaggerStore(args.db)
        print(json.dumps(store.stats(version), ensure_ascii=False, indent=2))
        store.close()
        return 0
    if args.cmd == "export":
        store = TaggerStore(args.db)
        n = store.export(version, args.output, "Gemini 受控词表 " + version)
        store.close()
        print("✅ 已导出 %d 条 → %s" % (n, args.output))
        return 0
    return 1


if __name__ == "__main__":
    sys.exit(main())
