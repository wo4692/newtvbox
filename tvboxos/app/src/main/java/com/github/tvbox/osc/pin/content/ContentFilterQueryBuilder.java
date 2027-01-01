package com.github.tvbox.osc.pin.content;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.pin.local.LocalCategory;
import com.github.tvbox.osc.pin.local.TmdbGenreZh;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 既有筛选面板状态（{@code MovieSort.SortData}）→ 内容库 {@code POST /v1/filter/query} 请求体。
 *
 * <p>严格不传 {@code uid / user_id / hide_states / exclude / token}；
 * 剧集 / 综艺分支评分下限硬锁 ≥6.0，绝不触发 400。</p>
 */
public final class ContentFilterQueryBuilder {

    /** /v1/works/options?channel=series 的 22 个展示题材 ID（按名称映射）。 */
    private static final Map<String, Integer> SERIES_GENRE_IDS = new HashMap<>();

    static {
        String[] names = {"动作", "冒险", "动画", "喜剧", "犯罪", "家庭", "悬疑", "科幻", "奇幻",
                "历史", "战争", "剧情", "爱情", "武侠", "古装", "恐怖", "惊悚", "灾难", "传记",
                "音乐", "歌舞", "其它"};
        for (int i = 0; i < names.length; i++) {
            SERIES_GENRE_IDS.put(names[i], 10001 + i);
        }
    }

    private ContentFilterQueryBuilder() {
    }

    /** {@code movie=true} 走电影分支（不传 channel）；否则走 series / variety 分支。 */
    public static JSONObject build(MovieSort.SortData s, boolean movie) {
        JSONObject body = new JSONObject();
        try {
            String channel = movie ? "" : channelOf(s);
            if (!movie) body.put("channel", channel);
            body.put("sort", sortOf(s, movie));
            if (movie) {
                body.put("score_min", scoreMinOf(s, 0d));
            } else {
                // 剧集/综艺/动画分支硬锁 [6.0, 10.0]
                body.put("score_min", Math.max(6.0d, scoreMinOf(s, 6.0d)));
            }
            int[] years = yearRangeOf(s);
            if (years != null) {
                JSONArray range = new JSONArray();
                range.put(years[0]);
                range.put(years[1]);
                body.put("yearRange", range);
            }
            List<String> regions = regionsOf(s);
            if (!regions.isEmpty()) {
                JSONArray arr = new JSONArray();
                for (String r : regions) arr.put(r);
                body.put("regions", arr);
            }
            List<Integer> genres = genresOf(s, movie, channel);
            if (!genres.isEmpty()) {
                JSONArray arr = new JSONArray();
                for (int g : genres) arr.put(g);
                body.put("genres", arr);
                body.put("genre_mode", "or");
            }
            body.put("limit", 60);
        } catch (Throwable ignored) {
        }
        return body;
    }

    /** 缓存 key：仅取影响查询的字段，避免每次多拼页码。 */
    public static String keyOf(MovieSort.SortData s, boolean movie) {
        return (movie ? "movie" : "tv") + ":" + build(s, movie).toString();
    }

    private static String channelOf(MovieSort.SortData s) {
        MovieSort.SortFilter row = LocalCategory.findType(s);
        String val = valueOf(s, row);
        if (val.contains("综艺")) return "variety";
        return "series";
    }

    private static String sortOf(MovieSort.SortData s, boolean movie) {
        MovieSort.SortFilter row = LocalCategory.findSort(s);
        String val = valueOf(s, row).toLowerCase(Locale.ROOT);
        if (val.contains("s") || val.contains("高分") || val.contains("评分")) {
            return movie ? "rating" : "score";
        }
        if (val.contains("r") || val.contains("首映") || val.contains("首播") || val.contains("年份")) {
            return "year";
        }
        return movie ? "hot" : "popularity.desc";
    }

    private static double scoreMinOf(MovieSort.SortData s, double fallback) {
        if (s == null || s.filterSelect == null) return fallback;
        double best = -1d;
        for (Map.Entry<String, String> e : s.filterSelect.entrySet()) {
            String key = e.getKey() == null ? "" : e.getKey().toLowerCase(Locale.ROOT);
            String val = e.getValue() == null ? "" : e.getValue();
            if (!key.contains("score") && !key.contains("评分")) continue;
            double d = parseScore(val);
            if (d > best) best = d;
        }
        return best >= 0 ? best : fallback;
    }

    private static double parseScore(String val) {
        String v = val == null ? "" : val.replace("≥", "").replace("以上", "").replace("分", "").trim();
        try {
            return Double.parseDouble(v);
        } catch (Throwable ignored) {
            return -1d;
        }
    }

    private static int[] yearRangeOf(MovieSort.SortData s) {
        String val = valueOf(s, LocalCategory.findYear(s));
        if (val.isEmpty() || val.contains("全部") || val.contains("不限")) return null;
        if (val.contains("2020")) return new int[]{2020, 2029};
        if (val.contains("2010")) return new int[]{2010, 2019};
        if (val.contains("2000")) return new int[]{2000, 2009};
        if (val.contains("90")) return new int[]{1990, 1999};
        if (val.contains("80")) return new int[]{1980, 1989};
        if (val.contains("70")) return new int[]{1970, 1979};
        if (val.contains("更早")) return new int[]{1900, 1969};
        String[] parts = val.split("[-~–—]");
        if (parts.length == 2) {
            try {
                return new int[]{Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim())};
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static List<String> regionsOf(MovieSort.SortData s) {
        String val = valueOf(s, LocalCategory.findArea(s));
        List<String> out = new ArrayList<>();
        if (val.isEmpty() || val.contains("全部") || val.contains("不限")) return out;
        if (val.contains("华语")) out.addAll(Arrays.asList("cn", "hk", "tw"));
        else if (val.contains("欧美")) out.addAll(Arrays.asList("us", "eu"));
        else if (val.contains("日本")) out.add("jp");
        else if (val.contains("韩国")) out.add("kr");
        else if (val.contains("美国")) out.add("us");
        else if (val.contains("英国")) out.add("eu");
        else if (val.contains("法国")) out.add("eu");
        else if (val.contains("德国")) out.add("eu");
        else if (val.contains("印度")) out.add("in");
        else if (val.contains("泰国")) out.add("sea");
        return out;
    }

    private static List<Integer> genresOf(MovieSort.SortData s, boolean movie, String channel) {
        List<Integer> out = new ArrayList<>();
        if (s == null) return out;
        int channelIdx = movie ? 0 : ("variety".equals(channel) ? 2 : 1);
        List<Integer> tmdbIds = TmdbGenreZh.ids(channelIdx, s.pinGenreMask);
        if (movie) {
            out.addAll(tmdbIds);
        } else {
            for (String name : TmdbGenreZh.names(channelIdx, s.pinGenreMask)) {
                Integer id = SERIES_GENRE_IDS.get(name);
                if (id != null && !out.contains(id)) out.add(id);
            }
        }
        return out;
    }

    private static String valueOf(MovieSort.SortData s, MovieSort.SortFilter row) {
        if (s == null || s.filterSelect == null || row == null || TextUtils.isEmpty(row.key)) return "";
        String v = s.filterSelect.get(row.key);
        return v == null ? "" : v.trim();
    }
}
