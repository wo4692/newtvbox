package com.github.tvbox.osc.pin.tmdb;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * TMDB 元数据（movie / tv 统一模型）。
 * 片名优先级：中文名 → 英文名 → 原文名（original_title/original_name）→ 原接口片名，由 {@link #pickTitle(String)} 实现。
 */
public final class TmdbMeta implements Serializable {

    public long tmdbId;
    public String mediaType = "movie";
    public String titleZh = "";
    public String titleEn = "";
    public String originalTitle = "";
    public String overview = "";
    public String overviewEn = "";
    public String posterPath = "";
    public String backdropPath = "";
    public int year;
    public int runtime;
    public double voteAvg;
    public int voteCount;
    public List<String> genres = new ArrayList<>();
    /** v3.1.21：原产国中文名（最多前 2 个用于详情页信息行）。 */
    public List<String> countries = new ArrayList<>();
    public List<String> directors = new ArrayList<>();
    public List<String> cast = new ArrayList<>();
    /** v3.1.4：导演/主演带 TMDB id 的引用（与 {@link #directors}/{@link #cast} 姓名列表同步）。 */
    public List<TmdbPersonRef> directorRefs = new ArrayList<>();
    public List<TmdbPersonRef> castRefs = new ArrayList<>();
    /** v3.1.23：编剧（job=Screenplay / Writer，不含 Story，≤5）。 */
    public List<TmdbPersonRef> writerRefs = new ArrayList<>();
    /** 剧集季摘要（/3/tv/{id} 的 seasons[]，0 逐季请求）。 */
    public List<TmdbSeasonBrief> seasons = new ArrayList<>();

    public boolean isMovie() {
        return "movie".equals(mediaType);
    }

    /** 片名优先级：中文名 → 英文名 → 原文名 → 原接口片名（审查 S8：中文名非空永远优先）。 */
    public String pickTitle(String seedTitle) {
        if (!isEmpty(titleZh)) return titleZh;
        if (!isEmpty(titleEn)) return titleEn;
        if (!isEmpty(originalTitle)) return originalTitle;
        return seedTitle == null ? "" : seedTitle;
    }

    public String pickOriginalName() {
        if (!isEmpty(originalTitle)) return originalTitle;
        if (!isEmpty(titleEn)) return titleEn;
        return "";
    }

    public String pickOverview(String seedOverview) {
        if (!isEmpty(overview)) return overview;
        if (!isEmpty(overviewEn)) return overviewEn;
        return seedOverview == null ? "" : seedOverview;
    }

    public String posterUrl() {
        return isEmpty(posterPath) ? "" : com.github.tvbox.osc.pin.PinConfig.IMG_POSTER_HD + posterPath;
    }

    public String backdropUrl() {
        return isEmpty(backdropPath) ? "" : com.github.tvbox.osc.pin.PinConfig.IMG_BACKDROP + backdropPath;
    }

    private static boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }
}
