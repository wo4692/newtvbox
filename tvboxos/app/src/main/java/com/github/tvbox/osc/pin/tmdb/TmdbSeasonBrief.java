package com.github.tvbox.osc.pin.tmdb;

import android.text.TextUtils;

import java.io.Serializable;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * TMDB 剧集季摘要（来自 /3/tv/{id} 的 seasons[]，不逐季请求）。
 * 可序列化，用于「查看全部季」7 列海报网格 Intent 传递与 Activity 状态保存。
 */
public final class TmdbSeasonBrief implements Serializable {

    public int season;
    public String name = "";
    /** 首播日期 yyyy-MM-dd（可能为空）。 */
    public String airDate = "";
    public int airYear;
    public String posterPath = "";
    public String overview = "";
    public int episodeCount;

    public TmdbSeasonBrief() {
    }

    public TmdbSeasonBrief copy() {
        TmdbSeasonBrief s = new TmdbSeasonBrief();
        s.season = season;
        s.name = name == null ? "" : name;
        s.airDate = airDate == null ? "" : airDate;
        s.airYear = airYear;
        s.posterPath = posterPath == null ? "" : posterPath;
        s.overview = overview == null ? "" : overview;
        s.episodeCount = episodeCount;
        return s;
    }

    /** 特别篇（season_number=0）与未来季不入「查看全部季」网格。 */
    public static boolean aired(TmdbSeasonBrief s) {
        if (s == null || s.season <= 0) return false;
        if (!TextUtils.isEmpty(s.airDate)) {
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
            return s.airDate.compareTo(today) <= 0;
        }
        // air_date 为空时按季号兜底，勿误判未来季
        if (s.airYear > 0) {
            int nowYear = Integer.parseInt(new SimpleDateFormat("yyyy", Locale.ROOT).format(new Date()));
            return s.airYear <= nowYear;
        }
        return true;
    }

    public String displayTitle() {
        return "第" + season + "季";
    }
}
