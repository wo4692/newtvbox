#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""声明式站点筛选器（替代 xiao.py 中硬编码的 remove_keys）。

功能：
  * 按 remove_keys / remove_name_keywords / remove_api_keywords / allow_types 过滤
  * 统一替换 drpy 路径、移除 jar 字段（保持与旧版 xiao.py 行为一致）
  * 按 name/key 去重（优先保留基础配置中的条目）
  * 输出可审计的筛选报告（每条被删站点都带原因）
"""

import argparse
import json
import sys
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
DEFAULT_RULES = BASE_DIR / "filter_rules.json"


def load_rules(path=DEFAULT_RULES, section="site"):
    with open(path, "r", encoding="utf-8") as f:
        rules = json.load(f)
    return rules.get(section, {})


def filter_sites(sites, base_sites=None, rules=None):
    """返回 (kept_sites, report)。不修改入参中的对象。"""
    rules = rules or {}
    remove_keys = {str(k).strip().lower() for k in rules.get("remove_keys", [])}
    name_kw = [str(k).strip() for k in rules.get("remove_name_keywords", []) if str(k).strip()]
    api_kw = [str(k).strip() for k in rules.get("remove_api_keywords", []) if str(k).strip()]
    allow_types = {str(t).strip() for t in rules.get("allow_types", []) if str(t).strip()}
    rewrite_api = rules.get("rewrite_api", {})
    strip_jar = bool(rules.get("strip_jar", True))
    dedupe_field = rules.get("dedupe_by", "name")

    report = {"input": len(sites), "removed": [], "deduped": [], "rewritten": 0, "kept": 0}
    kept = []
    for site in sites:
        if not isinstance(site, dict):
            report["removed"].append({"key": "", "name": "", "reason": "非对象条目"})
            continue
        key = str(site.get("key", ""))
        name = str(site.get("name", ""))
        api = str(site.get("api", ""))
        reasons = []
        if key.strip().lower() in remove_keys:
            reasons.append("命中 remove_keys")
        for kw in name_kw:
            if kw.lower() in name.lower() or kw.lower() in key.lower():
                reasons.append("命中名称关键词 %s" % kw)
                break
        for kw in api_kw:
            if kw.lower() in api.lower():
                reasons.append("命中 api 关键词 %s" % kw)
                break
        if allow_types and str(site.get("type", "")) not in allow_types:
            reasons.append("type 不在 allow_types")
        if reasons:
            report["removed"].append({"key": key, "name": name, "reason": "; ".join(reasons)})
            continue

        site = dict(site)
        changed = False
        for field in ("api", "ext"):
            val = site.get(field)
            if isinstance(val, str) and val in rewrite_api:
                site[field] = rewrite_api[val]
                changed = True
        if strip_jar and "jar" in site:
            site.pop("jar", None)
            changed = True
        if changed:
            report["rewritten"] += 1
        kept.append(site)

    if base_sites:
        base_values = {
            str(s.get(dedupe_field, "")) for s in base_sites if isinstance(s, dict)
        }
        seen = set()
        unique = []
        for site in kept:
            val = str(site.get(dedupe_field, ""))
            if val in base_values or (val and val in seen):
                report["deduped"].append({"key": site.get("key", ""), "name": site.get("name", "")})
                continue
            if val:
                seen.add(val)
            unique.append(site)
        kept = unique

    report["kept"] = len(kept)
    return kept, report


def insert_sites_at_key(base_sites, insert_sites, key_marker):
    for i, item in enumerate(base_sites):
        if item.get("key") == key_marker:
            return base_sites[:i] + insert_sites + base_sites[i:]
    print("⚠️ 未找到 key 为 %s 的插入点，追加到末尾" % key_marker, file=sys.stderr)
    return base_sites + insert_sites


def main(argv=None):
    p = argparse.ArgumentParser(description="声明式站点筛选器")
    p.add_argument("input", help="待筛选的 JSON 配置（含 sites 数组）")
    p.add_argument("--output", required=True, help="筛选后输出路径")
    p.add_argument("--base", help="基础配置，用于按 name 去重与确定插入点")
    p.add_argument("--rules", default=str(DEFAULT_RULES))
    p.add_argument("--report", help="筛选报告输出路径（JSON）")
    p.add_argument("--section", default="site")
    args = p.parse_args(argv)

    rules = load_rules(args.rules, args.section)
    data = json.loads(Path(args.input).read_text(encoding="utf-8"))
    base = json.loads(Path(args.base).read_text(encoding="utf-8")) if args.base else None
    base_sites = base.get("sites", []) if base else []

    kept, report = filter_sites(data.get("sites", []), base_sites, rules)
    if base:
        data["sites"] = insert_sites_at_key(
            base_sites, kept, rules.get("insert_after", "电影天堂")
        )
    else:
        data["sites"] = kept
    Path(args.output).write_text(
        json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    if args.report:
        Path(args.report).write_text(
            json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
        )
    print(
        "✅ 站点筛选完成：输入 %d → 删除 %d → 去重 %d → 保留 %d（改写 %d）"
        % (
            report["input"], len(report["removed"]), len(report["deduped"]),
            len(kept), report["rewritten"],
        )
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
