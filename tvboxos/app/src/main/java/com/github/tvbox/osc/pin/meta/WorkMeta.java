package com.github.tvbox.osc.pin.meta;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.tmdb.TmdbPersonRef;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 统一展示模型：详情页 UI 只认 {@link WorkMeta}，不关心来源。
 * origin: 0 片库 / 1 片库搜索命中 / 2 TMDB / 3 原接口（seed）。
 */
public final class WorkMeta implements Serializable {

    public static final int ORIGIN_PIN_LIB = 0;
    public static final int ORIGIN_PIN_SEARCH = 1;
    public static final int ORIGIN_TMDB = 2;
    public static final int ORIGIN_LOCAL = 3;

    public long pinId;
    public long tmdbId;
    public String title = "";
    public String titleOrig = "";
    public String overview = "";
    public String poster = "";
    public String backdrop = "";
    public String posterHd = "";
    public String workType = "";
    public int year;
    public int runtime;
    public int origin = ORIGIN_LOCAL;
    public double score;
    /** 评分来源标签：「综合评分」/「TMDB 评分」/ 空。 */
    public String scoreLabel = "";
    /** 后端原始评分来源（豆瓣/IMDb/tmdb/综合…），仅作内部参考。 */
    public String scoreSource = "";
    public List<String> genres = new ArrayList<>();
    /** v3.1.21：原产国中文名（信息行最前拼最多 2 个）。 */
    public List<String> countries = new ArrayList<>();
    public List<String> directors = new ArrayList<>();
    public List<String> cast = new ArrayList<>();
    /** v3.1.21：制片人姓名列表（与 producerPersons 同步，无 id 时兜底展示）。 */
    public List<String> producers = new ArrayList<>();
    /** v3.1.4：导演/主演人物引用（带 TMDB id，简介页超链接用）；本地库/seed 无 id 时为空，退姓名文本。 */
    public List<TmdbPersonRef> directorPersons = new ArrayList<>();
    public List<TmdbPersonRef> castPersons = new ArrayList<>();
    /** v3.1.21：制片人引用（job=Producer，≤5，置于导演上方）。 */
    public List<TmdbPersonRef> producerPersons = new ArrayList<>();
    /** 原接口下发的地区 / 语言（字段保留但 v3.1.1 起不再用于左栏信息行）。 */
    public String area = "";
    public String language = "";
    /** v3.1.1：本地库元数据已用 TMDB 二次覆盖（题材/海报/简介/导演/主演），来源标注「片库·TMDB」。 */
    public boolean tmdbRefined = false;
    /**
     * v3.1.19：带季查询带入的季号（0 = 无季）。&gt;0 时右栏片源匹配标题用 {@link #seasonTitle}，
     * 且 {@link MetaResolver} 不得用节目级 TMDB 详情覆盖 title/overview/year/poster。
     */
    public int season;
    /** v3.1.19：带季标题（如「现在就出发 第4季」）；无季为空串。 */
    public String seasonTitle = "";

    public String originNote() {
        // v3.1.3：TMDB 为主元数据来源统一标注
        if (origin == ORIGIN_TMDB || tmdbRefined) return "元数据来源 TMDB";
        switch (origin) {
            case ORIGIN_PIN_LIB:
            case ORIGIN_PIN_SEARCH:
                return "元数据来源 片库";
            default:
                return "元数据来源 原接口";
        }
    }

    /** 仅当明确是电影时才返回 true；空/未知类型不得默认电影（审查 S5）。 */
    public boolean isMovie() {
        return !TextUtils.isEmpty(workType) && PinConfig.isMovieChannel(workType);
    }

    /** 是否有明确类型（movie/series/variety/anime）。 */
    public boolean hasWorkType() {
        return PinConfig.isKnownChannel(workType);
    }

    public int displayYear() {
        return year > 0 ? year : 0;
    }

    /** 详情页信息行：国别（≤2，/ 分隔）· 年份 · 题材（≤3，/ 分隔）· 评分（v3.1.21 起国别置最前）。 */
    public String metaLine() {
        StringBuilder sb = new StringBuilder();
        String countryText = join(countries, 2, " / ");
        if (!TextUtils.isEmpty(countryText)) sb.append(countryText);
        if (year > 0) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(year);
        }
        String genreText = join(genres, 3, " / ");
        if (!TextUtils.isEmpty(genreText)) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(genreText);
        }
        if (score > 0) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(String.format(java.util.Locale.ROOT, "%.1f", score));
            if (!TextUtils.isEmpty(scoreLabel)) sb.append(" ").append(scoreLabel);
        }
        return sb.toString();
    }

    public static String join(List<String> list, int max, String sep) {
        if (list == null || list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size() && i < max; i++) {
            String s = list.get(i);
            if (TextUtils.isEmpty(s)) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(s);
        }
        return sb.toString();
    }

    public WorkMeta copy() {
        WorkMeta m = new WorkMeta();
        m.pinId = pinId;
        m.tmdbId = tmdbId;
        m.title = title;
        m.titleOrig = titleOrig;
        m.overview = overview;
        m.poster = poster;
        m.backdrop = backdrop;
        m.posterHd = posterHd;
        m.workType = workType;
        m.year = year;
        m.runtime = runtime;
        m.origin = origin;
        m.score = score;
        m.scoreLabel = scoreLabel;
        m.scoreSource = scoreSource;
        m.genres = new ArrayList<>(genres);
        m.countries = new ArrayList<>(countries);
        m.directors = new ArrayList<>(directors);
        m.cast = new ArrayList<>(cast);
        m.producers = new ArrayList<>(producers);
        m.directorPersons = copyRefs(directorPersons);
        m.castPersons = copyRefs(castPersons);
        m.producerPersons = copyRefs(producerPersons);
        m.area = area;
        m.language = language;
        m.tmdbRefined = tmdbRefined;
        m.season = season;
        m.seasonTitle = seasonTitle == null ? "" : seasonTitle;
        return m;
    }

    private static List<TmdbPersonRef> copyRefs(List<TmdbPersonRef> src) {
        List<TmdbPersonRef> out = new ArrayList<>();
        if (src == null) return out;
        for (TmdbPersonRef r : src) {
            if (r == null) continue;
            out.add(new TmdbPersonRef(r.id, r.name, r.role));
        }
        return out;
    }
}
