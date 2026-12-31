package com.github.tvbox.osc.pin.person;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinText;

/**
 * v3.1.2 TMDB 人物参演 / 执导作品（movie / tv 共用）。
 */
public final class TmdbCredit {

    public long tmdbId;
    /** "movie" 或 "tv"。 */
    public String mediaType = "movie";
    public String title = "";
    public String titleOrig = "";
    public int year;
    /** volatile：MetaResolver 后台线程仅海报字段写回，Adapter 主线程读取需保证可见性。 */
    public volatile String posterPath = "";
    /** v3.1.30：TMDB backdrop_path（海报缺失时由 PosterResolver 兜底）。 */
    public volatile String backdropPath = "";
    public String character = "";
    public String job = "";
    public double popularity;
    /** TMDB 评分（0~10，0 表示无评分）。 */
    public double voteAvg;
    /** 完整上映 / 首播日期（yyyy-MM-dd，可能为空）。 */
    public String date = "";
    /** TMDB 题材 ID 列表，用于电视剧剔除综艺 / 新闻节目。 */
    public int[] genreIds = new int[0];

    public boolean isDirector() {
        return "Director".equalsIgnoreCase(job);
    }

    public String roleLabel() {
        if (isDirector()) return "导演";
        String c = PinText.safe(character);
        return TextUtils.isEmpty(c) ? "演员" : ("演员 · " + c);
    }
}
