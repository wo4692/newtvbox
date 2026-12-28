package com.github.tvbox.osc.pin.search;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * v3.1.4 TMDB 直搜结果中的影视条目（movie / tv 统一模型，供结果网格卡片与详情跳转使用）。
 */
public final class TmdbVideoItem {

    public long tmdbId;
    /** {@code "movie"} 或 {@code "tv"}。 */
    public String mediaType = "movie";
    public String title = "";
    public String originalTitle = "";
    public String posterPath = "";
    public int year;
    public String overview = "";
    public double voteAvg;
    /** origin_country 列表（/discover/tv 自带；/discover/movie 需详情补取，缺失时保守保留）。 */
    public List<String> originCountry = new ArrayList<>();
    /** TMDB genre_ids（/discover 自带；供客户端综艺归属兜底判定，缺失时保守保留）。 */
    public List<Integer> genreIds = new ArrayList<>();

    public boolean isTv() {
        return "tv".equals(mediaType);
    }

    /** 卡片类型标签：电影 / 剧集。 */
    public String typeLabel() {
        return isTv() ? "剧集" : "电影";
    }

    /** 详情页 workType 枚举（movie → 电影，tv → 剧集）。 */
    public String workTypeChannel() {
        return isTv() ? PinConfig.CH_SERIES : PinConfig.CH_MOVIE;
    }

    public String posterUrl() {
        return TextUtils.isEmpty(posterPath) ? "" : PinConfig.IMG_POSTER + posterPath;
    }

    public String posterHdUrl() {
        return TextUtils.isEmpty(posterPath) ? "" : PinConfig.IMG_POSTER_HD + posterPath;
    }
}
