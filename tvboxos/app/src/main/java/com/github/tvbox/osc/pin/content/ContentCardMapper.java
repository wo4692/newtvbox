package com.github.tvbox.osc.pin.content;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.pin.local.LocalLibrary;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.pin.model.PinWork;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * 内容库 JSON → 端上模型映射（严格空值防御 + 身份权威以内容库 tmdb_id 为准）。
 *
 * <p>ID 约定：{@code movie} 用正 {@code tmdb_id}，其余频道用负 {@code -tmdb_id}；
 * {@code pinId=id}、{@code tmdbId=abs(id)}，与 {@code LocalLibrary.pinId} 一致。
 * 卡片角标统一 10 分制 {@code vote_avg}（保留 1 位），{@code score5} 不展示，
 * {@code ratings[]} 存 {@code WorkMeta.scoreSource}。</p>
 */
public final class ContentCardMapper {

    private ContentCardMapper() {
    }

    /** 按数据结构判定条目类型（非 key 名）。 */
    public static ChartItemKind kindOf(JSONObject o) {
        if (o == null) return ChartItemKind.EXTERNAL_CARD;
        long tmdbId = o.optLong("tmdb_id", 0L);
        String workType = PinWork.normalizeWorkType(o.optString("work_type", ""));
        if (!PinConfig.isKnownChannel(workType)) return ChartItemKind.EXTERNAL_CARD;
        String rawId = o.optString("id", "");
        if (TextUtils.isEmpty(rawId)) return ChartItemKind.EXTERNAL_CARD;
        long parsedId;
        try {
            parsedId = Long.parseLong(rawId.trim());
        } catch (NumberFormatException e) {
            return ChartItemKind.EXTERNAL_CARD;
        }
        if (tmdbId <= 0L) {
            // /v1/filter/query 电影分支只给正 tmdb id、无 tmdb_id 字段，与 fromHotCard 同口径推导；
            // 其余频道必须带 tmdb_id，避免把外源卡误判为 TMDB 卡。
            if (!PinConfig.CH_MOVIE.equals(workType) || parsedId <= 0L) {
                return ChartItemKind.EXTERNAL_CARD;
            }
            tmdbId = parsedId;
        }
        return ChartItemKind.TMDB_CARD;
    }

    /** 解析为统一展示体：TMDB 卡与外源卡共用一套渲染入口。 */
    public static ChartCard parseChartCard(JSONObject o) {
        return parseChartCard(o, 0);
    }

    public static ChartCard parseChartCard(JSONObject o, int rank) {
        if (o == null) return null;
        ChartItemKind kind = kindOf(o);
        if (kind == ChartItemKind.TMDB_CARD) {
            PinWork w = fromHotCard(o);
            return ChartCard.fromPinWork(w, rank > 0 ? rank : o.optInt("rank", 0));
        }
        ChartCard c = new ChartCard();
        c.kind = ChartItemKind.EXTERNAL_CARD;
        c.rank = rank > 0 ? rank : o.optInt("rank", 0);
        ExternalChartCard ext = toExternal(o);
        c.externalCard = ext;
        c.displayTitle = ext.displayTitle;
        c.displayPoster = ext.displayPoster;
        c.displayScore = ext.displayScore > 0
                ? String.format(Locale.ROOT, "%.1f", ext.displayScore) : "";
        c.displayYear = ext.displayYear;
        c.scoreSource = ext.ratingSource;
        c.searchTitle = ext.displayTitle;
        return c;
    }

    /** 热播 / 榜单 / 筛选 / 搜索条目 → PinWork（TMDB 卡专用）。 */
    public static PinWork fromHotCard(JSONObject o) {
        if (o == null) return null;
        PinWork w = PinWork.fromJson(o);
        if (w == null) return null;
        String wt = PinWork.normalizeWorkType(o.optString("work_type", w.workType));
        w.workType = PinConfig.isKnownChannel(wt) ? wt : PinConfig.CH_MOVIE;
        long rawId = o.optLong("id", w.id);
        long tmdbId = o.optLong("tmdb_id", 0L);
        if (tmdbId <= 0L) {
            // 电影分支 /v1/filter/query 只给正 id，无 tmdb_id；按内容库 ID 正负号推导
            tmdbId = Math.abs(rawId);
        }
        if (tmdbId <= 0L) return null;
        w.tmdbId = tmdbId;
        // 以内容库 tmdb_id 为权威，保证 (abs(id), work_type) 与 LocalLibrary.pinId 一致
        w.id = PinConfig.CH_MOVIE.equals(w.workType) ? tmdbId : -tmdbId;
        // 评分角标统一 10 分制 vote_avg，绝不取 score5；ratings[] 仅作来源信息
        w.voteAvg = optFiniteDouble(o, "vote_avg", 0d);
        w.douban = optFiniteDouble(o, "douban", w.douban);
        w.hasDouban = !o.isNull("douban") && w.douban > 0d;
        w.score = PinConfig.isMovieChannel(w.workType)
                ? (w.hasDouban ? w.douban : w.voteAvg) : w.voteAvg;
        w.scoreLabel = PinConfig.scoreSourceLabel(w.workType);
        JSONArray ratings = o.optJSONArray("ratings");
        String source = o.optString("score_source", o.optString("score_src", ""));
        if (TextUtils.isEmpty(source) && ratings != null && ratings.length() > 0) {
            JSONObject first = ratings.optJSONObject(0);
            if (first != null) source = first.optString("source", "");
        }
        w.scoreSource = source;
        w.poster = PosterResolver.normalizePath(o.optString("poster", w.poster));
        if (w.year <= 0) w.year = o.optInt("year", 0);
        return w;
    }

    /** 通用 PinWork 解析（供热搜词/搜索结果复用，同样遵守 ID 权威规则）。 */
    public static PinWork toPinWork(JSONObject o) {
        return fromHotCard(o);
    }

    /** PinWork → Movie.Video（详情入口统一 id="tmdb:"+mediaType+":"+abs(id)）。 */
    public static Movie.Video toVideo(PinWork w) {
        if (w == null || w.tmdbId <= 0) return null;
        String mediaType = WorkMeta.mediaTypeOfWorkType(w.workType);
        if (TextUtils.isEmpty(mediaType)) return null;
        Movie.Video v = new Movie.Video();
        v.id = "tmdb:" + mediaType + ":" + Math.abs(w.tmdbId);
        v.name = w.title;
        v.pic = PosterResolver.normalizePath(w.poster);
        v.year = w.year;
        v.note = w.scoreText();
        v.sourceKey = LocalLibrary.SOURCE_KEY;
        v.tag = w.workType;
        v.des = w.overview;
        v.actor = "";
        v.director = "";
        return v;
    }

    /** 外源榜条目解析：绝不构造 WorkMeta / PinWork 身份。 */
    public static ExternalChartCard toExternal(JSONObject o) {
        ExternalChartCard e = new ExternalChartCard();
        if (o == null) return e;
        e.id = o.optString("id", "");
        e.displayTitle = clean(o.optString("title", ""));
        // 审查 #9：先归一 TMDB 尺寸，再对外源地址做协议/host 收敛
        e.displayPoster = PosterResolver.normalizeExternalPoster(
                PosterResolver.normalizePath(
                        o.optString("poster_url", o.optString("poster", ""))));
        e.displayScore = optFiniteDouble(o, "rating", 0d);
        e.ratingSource = o.optString("rating_source", "");
        e.displayYear = o.optInt("year", 0);
        e.type = o.optString("type", "");
        e.popularity = optFiniteDouble(o, "popularity", 0d);
        e.searchTitle = e.displayTitle;
        return e;
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    /** A1：非有限浮点（NaN / Infinity）一律归零，避免渲染「NaN」评分角标。 */
    private static double optFiniteDouble(JSONObject o, String key, double fallback) {
        double v = o.optDouble(key, fallback);
        return Double.isNaN(v) || Double.isInfinite(v) ? 0d : v;
    }
}
