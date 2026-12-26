package com.github.tvbox.osc.pin.meta;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;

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
    public List<String> directors = new ArrayList<>();
    public List<String> cast = new ArrayList<>();
    /** 原接口下发的地区 / 语言（只用于左栏信息行，不占题材位，审查 I5/Q10）。 */
    public String area = "";
    public String language = "";

    public String originNote() {
        switch (origin) {
            case ORIGIN_PIN_LIB:
            case ORIGIN_PIN_SEARCH:
                return "元数据来源 片库";
            case ORIGIN_TMDB:
                return "元数据来源 TMDB";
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

    /** 详情页年份 · 地区/语言 · 题材 · 评分 一行文案。 */
    public String metaLine() {
        StringBuilder sb = new StringBuilder();
        if (year > 0) sb.append(year);
        String regionText = area == null ? "" : area.trim();
        String langText = language == null ? "" : language.trim();
        if (!langText.isEmpty()) regionText = regionText.isEmpty() ? langText : (regionText + " · " + langText);
        if (!regionText.isEmpty()) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(regionText);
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
        m.directors = new ArrayList<>(directors);
        m.cast = new ArrayList<>(cast);
        m.area = area;
        m.language = language;
        return m;
    }
}
