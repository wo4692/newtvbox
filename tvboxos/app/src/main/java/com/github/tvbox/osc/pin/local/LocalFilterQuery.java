package com.github.tvbox.osc.pin.local;

import java.util.List;

/**
 * 本地库查询条件（由 {@link LocalFilterBuilder} 从 {@code MovieSort.SortData} 构建）。
 *
 * <p>SQL 形态保持 minSdk 19 可用：只做级联 AND/OR + LIMIT/OFFSET，不用窗口函数/CTE；所有值走参数化。</p>
 */
public final class LocalFilterQuery {

    public static final int PAGE_LIMIT = 30;

    public static final int SORT_HOT = FilterMaps.SORT_HOT;
    public static final int SORT_YEAR = FilterMaps.SORT_YEAR;
    public static final int SORT_SCORE = FilterMaps.SORT_SCORE;

    /** 频道位：bit0 电影 / bit1 剧集 / bit2 综艺 / bit3 动画（与 works.channel 值一致）。 */
    public static final int CH_MOVIE = 1 << 0;
    public static final int CH_SERIES = 1 << 1;
    public static final int CH_VARIETY = 1 << 2;
    public static final int CH_ANIME = 1 << 3;
    public static final int CH_TV_ALL = CH_SERIES | CH_VARIETY | CH_ANIME;

    public int channelMask = CH_MOVIE;
    /** TMDB 题材位图（电影 19 位 / 剧集 16 位）。 */
    public int genreMask;
    /** 题材匹配方式：true = 多选 AND（默认），false = 任一命中。 */
    public boolean genreAnd = true;
    /** 国家/地区位图。 */
    public int countryMask;
    /** 「国外」：country_mask & CNY == 0 且 country_mask != 0。 */
    public boolean countryExclude;
    /** 年份闭区间（-1 = 不限）。 */
    public int yearMin = -1;
    public int yearMax = -1;
    /** 评分位图：bit0 6~7 / bit1 7~8 / bit2 8~9 / bit3 9+（多选并集）。 */
    public int scoreMask;
    /** 选项无法识别 → 直接返回空页（不查库、不崩）。 */
    public boolean impossible;
    public int sort = SORT_HOT;
    public int offset;
    public int limit = PAGE_LIMIT;

    /**
     * 生成 WHERE 子句（不含 "WHERE"），并顺序追加 {@code ?} 对应的参数到 {@code args}。
     */
    public String whereClause(List<String> args) {
        StringBuilder sb = new StringBuilder();
        int mask = channelMask == 0 ? CH_MOVIE : channelMask;
        sb.append("channel IN (");
        boolean first = true;
        for (int i = 0; i < 4; i++) {
            if ((mask & (1 << i)) == 0) continue;
            if (!first) sb.append(",");
            sb.append(i);
            first = false;
        }
        if (first) sb.append("0");
        sb.append(")");

        if (genreMask != 0) {
            // 注：rawQuery 的 String[] 参数按 TEXT 绑定，位运算结果与 TEXT 直接比较恒不相等，
            // 因此位图参数统一 CAST(? AS INTEGER)（仍全程参数化）。
            if (genreAnd) {
                sb.append(" AND (genres_mask & CAST(? AS INTEGER)) = CAST(? AS INTEGER)");
                args.add(String.valueOf(genreMask));
                args.add(String.valueOf(genreMask));
            } else {
                sb.append(" AND (genres_mask & CAST(? AS INTEGER)) <> 0");
                args.add(String.valueOf(genreMask));
            }
        }

        if (countryExclude) {
            sb.append(" AND ((country_mask & ").append(FilterMaps.MASK_CNY).append(") = 0 AND country_mask <> 0)");
        } else if (countryMask != 0) {
            sb.append(" AND (country_mask & CAST(? AS INTEGER)) <> 0");
            args.add(String.valueOf(countryMask));
        }

        if (yearMin >= 0) {
            sb.append(" AND year >= ?");
            args.add(String.valueOf(yearMin));
        }
        if (yearMax >= 0) {
            sb.append(" AND year <= ?");
            args.add(String.valueOf(yearMax));
        }

        if (scoreMask != 0) {
            StringBuilder sc = new StringBuilder();
            boolean any = false;
            for (int b = 0; b < 4; b++) {
                if ((scoreMask & (1 << b)) == 0) continue;
                if (any) sc.append(" OR ");
                any = true;
                int lo = 6 + b;
                if (b == 3) {
                    sc.append("(score >= ?)");
                    args.add(String.valueOf(lo));
                } else {
                    sc.append("(score >= ? AND score < ?)");
                    args.add(String.valueOf(lo));
                    args.add(String.valueOf(lo + 1));
                }
            }
            sb.append(" AND (").append(any ? sc.toString() : "1=0").append(")");
        }
        return sb.toString();
    }

    public String orderBy() {
        switch (sort) {
            case SORT_YEAR:
                return "year DESC, score DESC, hot_rank ASC";
            case SORT_SCORE:
                return "score DESC, year DESC, hot_rank ASC";
            case SORT_HOT:
            default:
                return "hot_rank ASC, year DESC, score DESC";
        }
    }
}
