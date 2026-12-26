package com.github.tvbox.osc.pin.local;

import com.github.tvbox.osc.bean.MovieSort;

import java.util.Locale;

/**
 * 分类接管判定（纯函数，只用分类名 + filters 结构，不依赖源/不依赖 id）。
 *
 * <p>只接管「电影筛选」「电视剧筛选 / 电视筛选」这类：名字含「筛选」且不含「榜单/排行/榜」，
 * 并且 filters 里存在 地区/年代/排序 行（豆瓣.js 的 movie / tv 满足；电影榜单、我的豆瓣、tv_hot 等不满足）。</p>
 */
public final class LocalCategory {

    private LocalCategory() {
    }

    public static final int NONE = 0;
    public static final int MOVIE = 1;
    public static final int TV = 2;

    /** 分类名是否属于「筛选」类（排除榜单/排行）。 */
    public static boolean isFilterTab(String name) {
        String n = clean(name);
        if (n.isEmpty()) return false;
        if (!n.contains("筛选")) return false;
        if (n.contains("榜")) return false;
        if (n.contains("排行")) return false;
        return true;
    }

    /** 判定该分类是否由本地库接管：NONE / MOVIE / TV。 */
    public static int detect(MovieSort.SortData s) {
        if (s == null) return NONE;
        String n = clean(s.name);
        if (!isFilterTab(n)) return NONE;

        int cat;
        if (n.contains("电视") || n.contains("剧集") || n.contains("剧")) {
            cat = TV;
        } else if (n.contains("电影")) {
            cat = MOVIE;
        } else {
            return NONE;
        }
        if (s.filters == null || s.filters.isEmpty()) return NONE;
        boolean hasKeyRow = false;
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            String fn = clean(f.name);
            String fk = clean(f.key);
            if (fn.contains("地区") || fn.contains("年代") || fn.contains("排序")
                    || "sort".equals(fk) || "area".equals(fk) || "year".equals(fk)
                    || "地区".equals(fk) || "年代".equals(fk)) {
                hasKeyRow = true;
                break;
            }
        }
        return hasKeyRow ? cat : NONE;
    }

    // ---------------- 行定位 ----------------

    public static MovieSort.SortFilter findArea(MovieSort.SortData s) {
        return find(s, "地区", "area", "region");
    }

    public static MovieSort.SortFilter findSort(MovieSort.SortData s) {
        return find(s, "排序", "sort");
    }

    public static MovieSort.SortFilter findYear(MovieSort.SortData s) {
        return find(s, "年代", "year");
    }

    /**
     * 电视「类型」行（电视剧 / 综艺 / 不限）。
     * v3.1.1 审查 I3：改为宽松匹配——文案含「类型」或 key 含 {@code type}（如 tvtype / type_id），
     * 避免行名叫「类型（电视剧/综艺）」或 key 不同时 TV 面板丢掉必需的频道切换行；
     * 同时不会误命中「题材」行（「题材」不含「类型」，key 也不含 type）。
     */
    public static MovieSort.SortFilter findType(MovieSort.SortData s) {
        if (s == null || s.filters == null) return null;
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            String fn = clean(f.name);
            String fk = clean(f.key);
            if (fn.contains("类型") || fk.contains("type")) return f;
        }
        return null;
    }

    public static MovieSort.SortFilter findPlatform(MovieSort.SortData s) {
        return find(s, "平台", "platform");
    }

    private static MovieSort.SortFilter find(MovieSort.SortData s, String nameHint, String... keys) {
        if (s == null || s.filters == null) return null;
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            String fn = clean(f.name);
            String fk = clean(f.key);
            if (fn.contains(nameHint) || fk.contains(nameHint)) return f;
            for (String k : keys) {
                if (k.equals(fk)) return f;
            }
        }
        return null;
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("\u3000", " ").trim().toLowerCase(Locale.ROOT);
    }
}
