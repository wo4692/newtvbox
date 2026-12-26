package com.github.tvbox.osc.pin.model;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code GET /v1/movies/{id}} 详情（电影 id 为正、剧集/综艺/动画为负）。
 * 电影详情没有独立 tmdb_id（用 id 即 TMDB ID）；剧集详情有 tmdb_id 正字段。
 */
public final class PinWorkDetail extends PinWork {

    public List<String> directors = new ArrayList<>();
    public List<String> cast = new ArrayList<>();
    public String posterHd = "";
    public String backdrop = "";
    public String region = "";
    public long resolvedTmdbId;

    public static PinWorkDetail fromDetailJson(JSONObject obj) {
        if (obj == null) return null;
        PinWork base = PinWork.fromJson(obj);
        if (base == null) return null;
        PinWorkDetail d = new PinWorkDetail();
        d.id = base.id;
        d.tmdbId = base.tmdbId;
        d.title = base.title;
        d.titleOrig = base.titleOrig;
        d.workType = base.workType;
        d.poster = base.poster;
        d.overview = base.overview;
        d.year = base.year;
        d.seasons = base.seasons;
        d.episodes = base.episodes;
        d.runtime = base.runtime;
        d.voteAvg = base.voteAvg;
        d.douban = base.douban;
        d.hasDouban = base.hasDouban;
        d.scoreSrc = base.scoreSrc;
        d.scoreSource = base.scoreSource;
        d.genres = base.genres;
        d.genreIds = base.genreIds;
        d.score = base.score;
        d.scoreLabel = base.scoreLabel;
        d.firstAirDate = base.firstAirDate;
        d.domainName = base.domainName;

        d.posterHd = obj.optString("poster_hd", "");
        d.backdrop = obj.optString("backdrop", "");
        d.region = PinWork.firstNonEmpty(obj.optString("domain_name", ""), obj.optString("region", ""));
        d.directors = PinWork.parseStringArray(obj.optJSONArray("directors"));
        d.cast = PinWork.parseStringArray(obj.optJSONArray("cast"));
        // 电影详情 tmdb_id 为 null，直接用 id；剧集详情 tmdb_id 为正数
        long tid = obj.optLong("tmdb_id", 0L);
        if (tid <= 0) tid = Math.abs(base.id);
        d.resolvedTmdbId = tid;
        if (d.year <= 0) d.year = base.displayYear();
        return d;
    }
}
