package com.github.tvbox.osc.pin.discover;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.search.TmdbVideoItem;

import java.util.Locale;

/**
 * {@link TmdbVideoItem} → {@link Movie.Video}（GridAdapter 零重写）。
 *
 * <p>{@code sourceKey="tmdb_discover"}、{@code id="tmdb:"+mediaType+":"+tmdbId}，
 * 供 GridFragment 点击分支直接还原条目并调用 {@code WorkEntry.openFromTmdbResult(...)}。</p>
 */
public final class DiscoverVideoMapper {

    public static final String SOURCE_KEY = "tmdb_discover";
    public static final String ID_PREFIX = "tmdb:";

    private DiscoverVideoMapper() {
    }

    public static String idOf(TmdbVideoItem item) {
        if (item == null) return "";
        return ID_PREFIX + item.mediaType + ":" + item.tmdbId;
    }

    public static Movie.Video toVideo(TmdbVideoItem item) {
        Movie.Video v = new Movie.Video();
        if (item == null) return v;
        v.id = idOf(item);
        v.sourceKey = SOURCE_KEY;
        v.name = TextUtils.isEmpty(item.title) ? item.originalTitle : item.title;
        v.pic = item.posterUrl();
        v.year = item.year;
        v.note = item.voteAvg > 0
                ? String.format(Locale.ROOT, "评分: %.1f", item.voteAvg)
                : item.typeLabel();
        v.tag = item.isTv() ? PinConfig.CH_SERIES : PinConfig.CH_MOVIE;
        return v;
    }

    /** 点击缓存未命中时的最小字段兜底，保证仍能打开 WorkEntry 详情。 */
    public static TmdbVideoItem fromVideo(Movie.Video video) {
        TmdbVideoItem item = new TmdbVideoItem();
        if (video == null || video.id == null) return item;
        String id = video.id.trim();
        if (id.startsWith(ID_PREFIX)) {
            String rest = id.substring(ID_PREFIX.length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                item.mediaType = rest.substring(0, sep);
                try {
                    item.tmdbId = Long.parseLong(rest.substring(sep + 1));
                } catch (Throwable ignored) {
                }
            }
        }
        item.title = video.name == null ? "" : video.name;
        item.originalTitle = item.title;
        item.year = video.year;
        if (!TextUtils.isEmpty(video.pic) && video.pic.startsWith(PinConfig.IMG_BASE)) {
            item.posterPath = video.pic.substring(PinConfig.IMG_BASE.length());
            int slash = item.posterPath.indexOf('/');
            if (slash >= 0) item.posterPath = item.posterPath.substring(slash + 1);
        }
        return item;
    }
}
