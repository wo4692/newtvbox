package com.github.tvbox.osc.pin.content;

import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 榜单 / 热播分组 key 词法分类器（动态发现，不硬编码完整清单）。
 *
 * <p>端点返回的 {@code groups} / {@code charts} 为权威目录，本类仅按 key 词法做频道分流与
 * 「外源榜 / 仅浏览」判定；条目本身类型一律由 {@link ContentCardMapper#kindOf} 按数据结构决定。</p>
 */
public final class ChartKeyClassifier {

    public enum Domain {
        MOVIE, TV, VARIETY, ANIME, EXTERNAL, BROWSE_ONLY, UNKNOWN
    }

    /** 参与主页 5 列交错的四个 *_hot 分组。 */
    public static final List<String> HOME_INTERLEAVE_KEYS = Arrays.asList(
            "movie_hot", "series_hot", "variety_hot", "anime_hot");

    private static final List<String> HOME_INTERLEAVE = HOME_INTERLEAVE_KEYS;

    /** 榜单首屏 *_rank 分组（与热播同 hot_card 结构，带 algorithm）。 */
    private static final List<String> RANK_GROUPS = Arrays.asList(
            "movie_rank", "series_rank", "variety_rank");

    private ChartKeyClassifier() {
    }

    public static boolean isHomeInterleaveGroup(String key) {
        return HOME_INTERLEAVE.contains(lower(key));
    }

    public static boolean isRankGroup(String key) {
        return RANK_GROUPS.contains(lower(key));
    }

    /** 外源榜（top250|douban|imdb）：仅榜单浏览子 tab，条目全 EXTERNAL_CARD。 */
    public static boolean isExternalChartKey(String key) {
        String k = lower(key);
        return k.contains("top250") || k.contains("top200") || k.contains("douban")
                || k.contains("imdb");
    }

    /** 仅浏览、不参与主页交错与榜单首屏的 key（filmarks_hot / 外源榜 / 区域票房榜等）。 */
    public static boolean isBrowseOnly(String key) {
        String k = lower(key);
        if ("filmarks_hot".equals(k)) return true;
        if (isExternalChartKey(k)) return true;
        return k.contains("filmarks") || k.startsWith("box_") || k.startsWith("classic_");
    }

    /** 频道归类（用于把动态发现的 charts 挂到对应导航 tab）。 */
    public static Domain domainOf(String key) {
        String k = lower(key);
        if (k.isEmpty()) return Domain.UNKNOWN;
        if (isExternalChartKey(k)) return Domain.EXTERNAL;
        if (k.contains("variety") || k.contains("show")) return Domain.VARIETY;
        if (k.contains("anime")) return Domain.ANIME;
        if (k.contains("movie") || k.contains("film")) return Domain.MOVIE;
        if (k.contains("tv") || k.contains("series") || k.contains("drama")) return Domain.TV;
        return Domain.BROWSE_ONLY;
    }

    /** 电影榜单的具名榜子 tab（按词法过滤动态目录）。 */
    public static List<String> movieChartKeys(List<String> allKeys) {
        List<String> out = new ArrayList<>();
        for (String k : allKeys) {
            Domain d = domainOf(k);
            if (d == Domain.MOVIE || (d == Domain.EXTERNAL && k.contains("movie"))) {
                out.add(k);
            }
        }
        return out;
    }

    /** 电视剧榜单的具名榜子 tab；外源榜仅作浏览 tab，不混入 TMDB 榜首屏。 */
    public static List<String> tvChartKeys(List<String> allKeys) {
        List<String> out = new ArrayList<>();
        for (String k : allKeys) {
            Domain d = domainOf(k);
            if (d == Domain.TV || (d == Domain.EXTERNAL && (k.contains("tv") || k.contains("top250")))) {
                out.add(k);
            }
        }
        return out;
    }

    public static List<String> varietyChartKeys(List<String> allKeys) {
        List<String> out = new ArrayList<>();
        for (String k : allKeys) {
            if (domainOf(k) == Domain.VARIETY) out.add(k);
        }
        return out;
    }

    private static String lower(String s) {
        return TextUtils.isEmpty(s) ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
