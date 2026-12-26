package com.github.tvbox.osc.pin.model;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 片库列表 / 搜索结果条目（统一展示模型）。
 *
 * <p>字段严格对齐后端契约：{@code id} 电影为正、剧集类为负；{@code work_type} ∈ movie/series/variety/anime；
 * {@code title_orig} 为原文名；电影有 {@code douban}/{@code score_src}，剧集类有 {@code score_source}/{@code ratings}。
 * 所有取值都做空值与类型容错。{@code score5} 是语区归一 5 分制，<b>不用于展示</b>。</p>
 */
public class PinWork implements Serializable {

    public long id;
    public long tmdbId;
    public String title = "";
    public String titleOrig = "";
    public String workType = "";
    public String poster = "";
    public String overview = "";
    public int year;
    public int seasons;
    public int episodes;
    public int runtime;
    public double voteAvg;
    public double douban;
    public boolean hasDouban;
    public String scoreSrc = "";
    public String scoreSource = "";
    public List<String> genres = new ArrayList<>();
    public int[] genreIds = new int[0];
    /** 展示用评分（电影 douban ?? vote_avg；剧集类 vote_avg）。 */
    public double score;
    /** 评分来源文案：「综合评分」/「TMDB 评分」。 */
    public String scoreLabel = "";
    public String firstAirDate = "";
    public String domainName = "";

    public boolean isMovie() {
        return PinConfig.CH_MOVIE.equals(workType) || TextUtils.isEmpty(workType);
    }

    public String typeLabel() {
        return PinConfig.workTypeLabel(workType);
    }

    /** 卡片题材文案，最多展示 2 个。 */
    public String genreText() {
        List<String> list = genres;
        if ((list == null || list.isEmpty()) && genreIds != null && genreIds.length > 0) {
            list = PinGenreDictionary.mapNames(workType, genreIds);
        }
        if (list == null || list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size() && i < 2; i++) {
            String g = list.get(i);
            if (TextUtils.isEmpty(g)) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(g);
        }
        return sb.toString();
    }

    /** 年份展示：仅当有有效年份。 */
    public int displayYear() {
        if (year > 0) return year;
        if (!TextUtils.isEmpty(firstAirDate) && firstAirDate.length() >= 4) {
            try {
                return Integer.parseInt(firstAirDate.substring(0, 4));
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    public String scoreText() {
        if (score <= 0) return "";
        return String.format(java.util.Locale.ROOT, "%.1f", score);
    }

    // ---------------- 解析 ----------------

    public static PinWork fromJson(JSONObject obj) {
        if (obj == null) return null;
        PinWork w = new PinWork();
        w.id = obj.optLong("id", 0L);
        w.tmdbId = obj.optLong("tmdb_id", 0L);
        w.title = clean(obj.optString("title", ""));
        w.titleOrig = clean(obj.optString("title_orig", obj.optString("original_title", "")));
        w.workType = normalizeWorkType(obj.optString("work_type", obj.optString("type", "")));
        w.poster = firstNonEmpty(obj.optString("poster", ""), obj.optString("poster_url", ""));
        w.overview = clean(obj.optString("overview", obj.optString("synopsis", "")));
        w.year = obj.optInt("year", 0);
        w.seasons = obj.optInt("seasons", 0);
        w.episodes = obj.optInt("episodes", 0);
        w.runtime = obj.optInt("runtime", obj.optInt("duration_min", 0));
        w.voteAvg = obj.optDouble("vote_avg", obj.optDouble("rating", 0d));
        w.firstAirDate = obj.optString("first_air_date", "");
        w.domainName = obj.optString("domain_name", "");
        w.scoreSrc = obj.optString("score_src", "");
        w.scoreSource = obj.optString("score_source", "");
        if (!obj.isNull("douban")) {
            double d = obj.optDouble("douban", 0d);
            if (d > 0) {
                w.douban = d;
                w.hasDouban = true;
            }
        }
        w.genres = parseStringArray(obj.optJSONArray("genres"));
        w.genreIds = parseIntArray(obj.optJSONArray("genre_ids"));
        if (w.year <= 0) w.year = w.displayYear();
        w.score = w.isMovie() ? (w.hasDouban ? w.douban : w.voteAvg) : w.voteAvg;
        w.scoreLabel = PinConfig.scoreSourceLabel(w.workType);
        return w;
    }

    public static List<PinWork> fromArray(JSONArray array) {
        List<PinWork> list = new ArrayList<>();
        if (array == null) return list;
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            PinWork w = fromJson(obj);
            if (w != null) list.add(w);
        }
        return list;
    }

    public static String normalizeWorkType(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String t = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if ("tv".equals(t)) return PinConfig.CH_SERIES;
        if ("movie".equals(t) || "series".equals(t) || "variety".equals(t) || "anime".equals(t)) return t;
        return t;
    }

    public static List<String> parseStringArray(JSONArray array) {
        List<String> list = new ArrayList<>();
        if (array == null) return list;
        for (int i = 0; i < array.length(); i++) {
            String v = array.optString(i, "");
            if (!TextUtils.isEmpty(v)) list.add(v);
        }
        return list;
    }

    public static int[] parseIntArray(JSONArray array) {
        if (array == null) return new int[0];
        int[] out = new int[array.length()];
        int n = 0;
        for (int i = 0; i < array.length(); i++) {
            int v = array.optInt(i, 0);
            if (v > 0) out[n++] = v;
        }
        if (n == out.length) return out;
        int[] trimmed = new int[n];
        System.arraycopy(out, 0, trimmed, 0, n);
        return trimmed;
    }

    public static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    public static String firstNonEmpty(String a, String b) {
        if (!TextUtils.isEmpty(a)) return a;
        return b == null ? "" : b;
    }
}
