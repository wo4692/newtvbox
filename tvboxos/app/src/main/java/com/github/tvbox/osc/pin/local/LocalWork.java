package com.github.tvbox.osc.pin.local;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.pin.model.PinWork;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 本地片库一行（{@code works} 表）对应的模型，负责转换到 UI 模型：
 * {@link #toVideo()} / {@link #toPinWork()} / {@link #toWorkMeta()}。
 */
public final class LocalWork {

    public long id;
    public long tmdbId;
    /** 0 电影 / 1 剧集 / 2 综艺 / 3 动画。 */
    public int channel;
    public String title = "";
    public String titleOrig = "";
    public int year;
    public int genresMask;
    public int countryMask;
    public double score;
    public double voteAvg;
    public double douban;
    public String poster = "";
    public int hotRank;

    public boolean isMovie() {
        return channel == 0;
    }

    /** 频道字面量：movie / series / variety / anime。 */
    public String channelLiteral() {
        switch (channel) {
            case 1:
                return PinConfig.CH_SERIES;
            case 2:
                return PinConfig.CH_VARIETY;
            case 3:
                return PinConfig.CH_ANIME;
            default:
                return PinConfig.CH_MOVIE;
        }
    }

    /** 频道字面量 → channel（0 电影 / 1 剧集 / 2 综艺 / 3 动画），未知按电影。 */
    public static int channelOfLiteral(String literal) {
        if (PinConfig.CH_SERIES.equals(literal)) return 1;
        if (PinConfig.CH_VARIETY.equals(literal)) return 2;
        if (PinConfig.CH_ANIME.equals(literal)) return 3;
        return 0;
    }

    /** 官方题材中文名（由位图反查，天然与 TMDB 对齐）。 */
    public List<String> genreNames() {
        return TmdbGenreZh.names(channel, genresMask);
    }

    public String scoreText() {
        if (score <= 0) return "";
        return String.format(Locale.ROOT, "%.1f", score);
    }

    /** 卡片左上角只显示评分（与原 fix瓜子 卡片一致，不塞题材/文案）。 */
    public String cardNote() {
        String s = scoreText();
        return TextUtils.isEmpty(s) ? "" : ("评分: " + s);
    }

    /** 列表卡片模型：id=works.id、sourceKey=pinlib、note=评分。 */
    public Movie.Video toVideo() {
        Movie.Video v = new Movie.Video();
        v.id = String.valueOf(id);
        v.name = title;
        v.pic = poster;
        v.year = year;
        v.note = cardNote();
        v.sourceKey = LocalLibrary.SOURCE_KEY;
        v.tag = channelLiteral();
        return v;
    }

    /** 搜索/卡片模型（无网络字段）。 */
    public PinWork toPinWork() {
        PinWork w = new PinWork();
        w.id = id;
        w.tmdbId = tmdbId;
        w.title = title;
        w.titleOrig = titleOrig;
        w.workType = channelLiteral();
        w.poster = poster;
        w.year = year;
        w.voteAvg = voteAvg;
        w.douban = douban;
        w.hasDouban = douban > 0;
        w.score = score;
        w.scoreLabel = PinConfig.scoreSourceLabel(w.workType);
        w.genres = new ArrayList<>(genreNames());
        return w;
    }

    /** 详情页展示模型。 */
    public WorkMeta toWorkMeta() {
        WorkMeta m = new WorkMeta();
        m.pinId = id;
        m.tmdbId = tmdbId;
        m.title = title;
        m.titleOrig = titleOrig;
        m.year = year;
        // v3.1.30：本地库 w342 全 URL 统一归一 w500，避免与搜索卡/简介页尺寸不一致
        String hdPoster = PosterResolver.normalizePath(poster);
        m.poster = hdPoster;
        m.posterHd = hdPoster;
        m.workType = channelLiteral();
        m.mediaType = isMovie() ? "movie" : "tv";
        m.score = score;
        m.scoreLabel = PinConfig.scoreSourceLabel(m.workType);
        m.genres = new ArrayList<>(genreNames());
        m.origin = WorkMeta.ORIGIN_PIN_LIB;
        return m;
    }
}
