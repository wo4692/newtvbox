package com.github.tvbox.osc.pin;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * v3.1.0 片库 / TMDB 常量、开关、线程池的唯一来源。
 *
 * <p>注意：这里只是「片库数据服务」与「TMDB 元数据服务」的客户端配置，
 * 与 TVBox 播放源接口（{@code HawkConfig.API_URL}）完全独立，不内置任何播放源。</p>
 */
public final class PinConfig {

    private PinConfig() {
    }

    /** 必须显式带浏览器型 UA：Cloudflare bot fight mode 会 403 拦截裸 okhttp / Python-urllib。 */
    public static final String UA = "Mozilla/5.0 (Linux; Android 9; TV) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36 tvbox-osc/3.1.3";

    public static final String DEF_PIN_BASE = "https://api.truegrid.cc.cd";
    /** 实测 api.themoviedb.org 在部分网络不可达，默认用 api.tmdb.org。 */
    public static final String DEF_TMDB_BASE = "https://api.tmdb.org/3";
    public static final String IMG_BASE = "https://image.tmdb.org/t/p/";
    public static final String IMG_POSTER = IMG_BASE + "w342";
    public static final String IMG_POSTER_HD = IMG_BASE + "w500";
    public static final String IMG_BACKDROP = IMG_BASE + "w780";
    public static final int TIMEOUT_S = 15;

    /** 频道字面量。 */
    public static final String CH_MOVIE = "movie";
    public static final String CH_SERIES = "series";
    public static final String CH_VARIETY = "variety";
    public static final String CH_ANIME = "anime";

    public static final String[] CHANNELS = {CH_MOVIE, CH_SERIES, CH_VARIETY, CH_ANIME};
    public static final String[] CHANNEL_LABELS = {"电影", "剧集", "综艺", "动画"};

    /** 评分下限选项：不限 / ≥6 / ≥7 / ≥8 / ≥9（电影 0–10；剧集类后端强制 ≥6）。 */
    public static final int[] SCORE_OPTIONS = {0, 6, 7, 8, 9};
    public static final String[] SCORE_LABELS = {"不限", "≥6", "≥7", "≥8", "≥9"};

    /** 电影排序（后端枚举 rating / hot / year）。 */
    public static final String[] SORTS_MOVIE = {"rating", "hot", "year"};
    public static final String[] SORT_LABELS_MOVIE = {"评分", "热度", "年份"};

    /** 剧集/综艺/动画排序（后端枚举 score / year / popularity.desc）。 */
    public static final String[] SORTS_TV = {"score", "year", "popularity.desc"};
    public static final String[] SORT_LABELS_TV = {"评分", "年份", "热度"};

    public static final int PAGE_LIMIT = 20;

    public static final ExecutorService IO = Executors.newFixedThreadPool(3);

    /**
     * v3.1.1 本地片库专用单线程：解压 assets → 只读打开 SQLite → 查询。
     * 与 {@link #IO} 分离，避免本地库解压占满网络线程，同时保证解压/打开串行不并发。
     */
    public static final ExecutorService LIB_IO = Executors.newSingleThreadExecutor();

    public static final Handler MAIN = new Handler(Looper.getMainLooper());

    // ---------------- 配置读取 ----------------

    public static String pinBase() {
        String v = null;
        try {
            v = Hawk.get(HawkConfig.PIN_API_BASE, "");
        } catch (Throwable ignored) {
        }
        if (!TextUtils.isEmpty(v)) return normalizeBase(v);
        // 审查 G1：构建期默认值优先于硬编码常量（改 build.gradle 即生效）
        String built = "";
        try {
            built = BuildConfig.PIN_BASE_URL;
        } catch (Throwable ignored) {
        }
        return normalizeBase(TextUtils.isEmpty(built) ? DEF_PIN_BASE : built);
    }

    public static String tmdbBase() {
        String v = null;
        try {
            v = Hawk.get(HawkConfig.TMDB_API_BASE, "");
        } catch (Throwable ignored) {
        }
        return normalizeBase(TextUtils.isEmpty(v) ? DEF_TMDB_BASE : v);
    }

    /** TMDB Bearer Token：设置页覆盖值优先，否则用 BuildConfig 注入的内置值（可能为空）。 */
    public static String tmdbToken() {
        String v = null;
        try {
            v = Hawk.get(HawkConfig.TMDB_TOKEN, "");
        } catch (Throwable ignored) {
        }
        if (!TextUtils.isEmpty(v)) return v.trim();
        String built = "";
        try {
            built = BuildConfig.TMDB_TOKEN;
        } catch (Throwable ignored) {
        }
        return built == null ? "" : built.trim();
    }

    /** TMDB v3 api_key：仅当没有 Bearer token 时作为兜底参数使用。 */
    public static String tmdbApiKey() {
        String built = "";
        try {
            built = BuildConfig.TMDB_API_KEY;
        } catch (Throwable ignored) {
        }
        return built == null ? "" : built.trim();
    }

    public static boolean tmdbEnabled() {
        boolean enabled = true;
        try {
            enabled = Hawk.get(HawkConfig.TMDB_ENABLED, true);
        } catch (Throwable ignored) {
        }
        if (!enabled) return false;
        // 无凭据时自动跳过 TMDB 兜底
        return !TextUtils.isEmpty(tmdbToken()) || !TextUtils.isEmpty(tmdbApiKey());
    }

    /**
     * v3.1.3：搜索是否走片库调试路径（默认 false = 全部片源全源搜索）。
     * <p>仅为调试开关（无设置页 UI，需通过 Hawk 键 {@code pin_library_search} 或改默认值开启）；
     * 旧键 {@code pin_legacy_search}（v3.1.0「逐站点搜索回滚」）已在 v3.1.3 移除，不再读取，
     * 曾设置过该键的用户升级后统一按「默认全源搜索」行为。</p>
     */
    public static boolean pinLibrarySearch() {
        try {
            return Hawk.get(HawkConfig.PIN_LIBRARY_SEARCH, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 逐站点搜索开关：v3.1.3 起默认走全源（{@code !pinLibrarySearch()}）。 */
    public static boolean legacySiteSearch() {
        return !pinLibrarySearch();
    }

    /** v3.1.1 回滚开关：false 时禁用内置本地片库（列表/搜索退回原站点路径与片库接口兜底）。 */
    public static boolean localLibraryEnabled() {
        try {
            return Hawk.get(HawkConfig.PIN_LOCAL_LIB, true);
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static String normalizeBase(String base) {
        String b = base == null ? "" : base.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }

    // ---------------- 频道 / 排序 / 评分 ----------------

    public static boolean isMovieChannel(String channel) {
        return TextUtils.isEmpty(channel) || CH_MOVIE.equals(channel);
    }

    /** 是否为明确的受支持频道（非空且 ∈ movie/series/variety/anime）。 */
    public static boolean isKnownChannel(String channel) {
        if (TextUtils.isEmpty(channel)) return false;
        String c = channel.trim().toLowerCase(Locale.ROOT);
        return CH_MOVIE.equals(c) || CH_SERIES.equals(c) || CH_VARIETY.equals(c) || CH_ANIME.equals(c);
    }

    public static String normalizeChannel(String channel) {
        if (TextUtils.isEmpty(channel)) return CH_MOVIE;
        String c = channel.trim().toLowerCase(Locale.ROOT);
        if (CH_SERIES.equals(c) || CH_VARIETY.equals(c) || CH_ANIME.equals(c) || CH_MOVIE.equals(c)) return c;
        return CH_MOVIE;
    }

    public static String channelLabel(String channel) {
        String c = normalizeChannel(channel);
        for (int i = 0; i < CHANNELS.length; i++) {
            if (CHANNELS[i].equals(c)) return CHANNEL_LABELS[i];
        }
        return CHANNEL_LABELS[0];
    }

    /** work_type → 中文标签（顺手归一 tv → series，审查 Q8）。 */
    public static String workTypeLabel(String workType) {
        if (TextUtils.isEmpty(workType)) return "";
        String t = workType.trim().toLowerCase(Locale.ROOT);
        if ("tv".equals(t) || "teleplay".equals(t) || "drama".equals(t)) t = CH_SERIES;
        if (CH_MOVIE.equals(t)) return "电影";
        if (CH_SERIES.equals(t)) return "剧集";
        if (CH_VARIETY.equals(t)) return "综艺";
        if (CH_ANIME.equals(t)) return "动画";
        return workType;
    }

    public static String[] sortsFor(String channel) {
        return isMovieChannel(channel) ? SORTS_MOVIE : SORTS_TV;
    }

    public static String[] sortLabelsFor(String channel) {
        return isMovieChannel(channel) ? SORT_LABELS_MOVIE : SORT_LABELS_TV;
    }

    /** 分频道排序：索引容错。 */
    public static String sortFor(String channel, int idx) {
        String[] sorts = sortsFor(channel);
        if (idx < 0 || idx >= sorts.length) idx = 0;
        return sorts[idx];
    }

    /**
     * 排序枚举容错映射：
     * 电影：score / score.desc → rating，mix → hot，year 保留；非法 → rating。
     * 剧集类：vote_average.desc → score，first_air_date.desc → year；非法 → popularity.desc。
     */
    public static String normalizeSort(String channel, String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (isMovieChannel(channel)) {
            if ("rating".equals(s) || "score".equals(s) || "score.desc".equals(s) || "vote_average.desc".equals(s)) return "rating";
            if ("hot".equals(s) || "mix".equals(s) || "popularity.desc".equals(s)) return "hot";
            if ("year".equals(s) || "release_date.desc".equals(s)) return "year";
            return "rating";
        }
        if ("score".equals(s) || "vote_average.desc".equals(s) || "rating".equals(s)) return "score";
        if ("year".equals(s) || "first_air_date.desc".equals(s)) return "year";
        if ("popularity.desc".equals(s) || "hot".equals(s) || "mix".equals(s)) return "popularity.desc";
        return "popularity.desc";
    }

    public static String sortLabel(String channel, String sort) {
        String normalized = normalizeSort(channel, sort);
        String[] sorts = sortsFor(channel);
        String[] labels = sortLabelsFor(channel);
        for (int i = 0; i < sorts.length; i++) {
            if (sorts[i].equals(normalized)) return labels[i];
        }
        return labels[0];
    }

    /**
     * 评分下限：0 = 不传（电影默认 0，剧集类后端默认 6）。
     * 剧集/综艺/动画分支后端强制 6.0–10.0，<6 会 400，因此绝不传 <6；也绝不 +0.1。
     */
    public static int scoreMinFor(String channel, int option) {
        if (option <= 0) return 0;
        if (!isMovieChannel(channel) && option < 6) return 6;
        if (option > 10) return 10;
        return option;
    }

    public static String scoreLabel(int option) {
        for (int i = 0; i < SCORE_OPTIONS.length; i++) {
            if (SCORE_OPTIONS[i] == option) return SCORE_LABELS[i];
        }
        return SCORE_LABELS[0];
    }

    /**
     * 卡片评分来源文案：电影「综合评分」，剧集/综艺/动画「TMDB 评分」。
     * 审查 Q7：与 {@code PinWork.isMovie()} 同口径（空 work_type 视为电影 → 综合评分）。
     */
    public static String scoreSourceLabel(String workType) {
        return isMovieChannel(workType) ? "综合评分" : "TMDB 评分";
    }

    public static List<String> splitToList(String raw) {
        List<String> list = new ArrayList<>();
        if (raw == null) return list;
        String[] parts = raw.split("\u0001");
        for (String p : parts) {
            if (p != null && !p.isEmpty()) list.add(p);
        }
        return list;
    }

    public static String joinFromList(List<String> list) {
        StringBuilder sb = new StringBuilder();
        if (list != null) {
            for (String s : list) {
                if (s == null || s.isEmpty()) continue;
                if (sb.length() > 0) sb.append("\u0001");
                sb.append(s);
            }
        }
        return sb.toString();
    }
}
