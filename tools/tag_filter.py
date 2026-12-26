#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""标签级筛选器：消费 gemini_tagger.py 导出的语义标签，按 filter_rules.json 过滤。

支持：
  * exclude_any / include_any / require_all：按类别 + 标签值做集合判定
  * min_vote_average：结合 TMDB 评分兜底
  * 输出可审计的 keep/block 报告；可选生成 TVBox rules 的正则片段
    （默认不改动主配置，需显式 --emit-regex）
"""

import argparse
import json
import re
import sys
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
DEFAULT_RULES = BASE_DIR / "filter_rules.json"


def load_rules(path=DEFAULT_RULES):
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f).get("tag", {})


def _match(tags, mapping, mode):
    """mode='any'：任一类别命中任一指定标签即 True；mode='all'：全部指定条件均需命中。"""
    if not mapping:
        return False if mode == "any" else True
    results = []
    for cat, values in mapping.items():
        actual = set(tags.get(cat, []))
        results.append(bool(actual.intersection(values)))
    return any(results) if mode == "any" else all(results)


def filter_tagged(items, rules=None):
    rules = rules or {}
    exclude_any = rules.get("exclude_any", {})
    include_any = rules.get("include_any", {})
    require_all = rules.get("require_all", {})
    min_rating = float(rules.get("min_vote_average", 0) or 0)

    kept, blocked = [], []
    for item in items:
        tags = item.get("tags", {})
        reasons = []
        if _match(tags, exclude_any, "any"):
            reasons.append("命中排除标签 " + json.dumps(exclude_any, ensure_ascii=False))
        if include_any and not _match(tags, include_any, "any"):
            reasons.append("未命中任一包含标签")
        if not _match(tags, require_all, "all"):
            reasons.append("未满足全部必需标签")
        rating = item.get("vote_average") or item.get("rating")
        if min_rating > 0 and rating is not None and float(rating) < min_rating:
            reasons.append("评分低于 %.1f" % min_rating)
        if reasons:
            blocked.append({**item, "block_reason": "; ".join(reasons)})
        else:
            kept.append(item)
    return kept, blocked


def _safe_regex(title):
    text = re.sub(r"\s+", "", title)
    return re.escape(text)


def build_tvbox_regex(blocked, max_regex=100):
    """把被拦截的标题生成 TVBox rules 可用的 regex 数组（仅显式启用时输出）。"""
    titles = []
    seen = set()
    for item in blocked:
        title = (item.get("title") or "").strip()
        if len(title) >= 4 and title not in seen:
            seen.add(title)
            titles.append(_safe_regex(title))
        if len(titles) >= max_regex:
            break
    return [{"name": "语义筛选", "regex": titles, "hosts": [""]}] if titles else []


def main(argv=None):
    p = argparse.ArgumentParser(description="Gemini 语义标签筛选器")
    p.add_argument("input", help="gemini_tagger.py export 的 JSON 文件")
    p.add_argument("--output", required=True, help="筛选后保留列表输出路径")
    p.add_argument("--blocked", help="被拦截条目报告输出路径")
    p.add_argument("--rules", default=str(DEFAULT_RULES))
    p.add_argument("--emit-regex", help="额外输出 TVBox rules JSON 片段")
    p.add_argument("--max-regex", type=int, default=100)
    args = p.parse_args(argv)

    data = json.loads(Path(args.input).read_text(encoding="utf-8"))
    items = data.get("items", data) if isinstance(data, dict) else data
    rules = load_rules(args.rules)
    kept, blocked = filter_tagged(items, rules)

    Path(args.output).write_text(
        json.dumps({"count": len(kept), "items": kept}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    if args.blocked:
        Path(args.blocked).write_text(
            json.dumps({"count": len(blocked), "items": blocked}, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
    if args.emit_regex:
        Path(args.emit_regex).write_text(
            json.dumps(
                build_tvbox_regex(blocked, max_regex=args.max_regex or rules.get("max_regex", 100)),
                ensure_ascii=False, indent=2,
            ),
            encoding="utf-8",
        )
    print("✅ 标签筛选完成：输入 %d → 保留 %d / 拦截 %d" % (len(items), len(kept), len(blocked)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
