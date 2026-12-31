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
    /** volatile：MetaResolver 后台线程仅海报字段写回，Adapter 主线程读取需保证可见性。 */
    public volatile String posterPath = "";
    /** v3.1.30：TMDB backdrop_path（海报缺失时由 PosterResolver 兜底，避免空白卡片）。 */
    public volatile String backdropPath = "";
    public int year;
    public String overview = "";
    public double voteAvg;
    /** v3.1.21：TMDB popularity（宽松召回同档排序用）。 */
    public double popularity;
    /** v3.1.20：TMDB vote_count（discover 客户端票数门槛兜底；搜索条目同样透传）。 */
    public int voteCount;
    /** v3.1.20：首映/首播日期（movie: release_date / tv: first_air_date，yyyy-MM-dd，缺失为空串）。 */
    public String releaseDate = "";
    /**
     * v3.1.19：带季查询经季详情富化后的季号（0 = 未富化）。
     * 富化成功后 {@link #title} 会被改写为带季标题（如「现在就出发 第4季」），
     * {@link #posterPath}/{@link #overview}/{@link #year} 换成季海报 / 季简介 / 季播出年。
     */
    public int seasonNumber;
    /** v3.1.19：是否已由 TMDB 季详情富化（true 时 title 即带季标题）。 */
    public boolean seasonEnriched;
    /** v3.1.19：带季标题（富化后与 title 一致；未富化为空串）。 */
    public String seasonTitle = "";
    /** v3.1.19：季集数（仅富化后有值，卡片标签展示用）。 */
    public int episodeCount;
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

    /** v3.1.30：统一经 PosterResolver 输出 w500 海报 / 横图兜底 / 源站 pic / 文字占位。 */
    public com.github.tvbox.osc.pin.image.PosterResolver.Result posterResult() {
        return com.github.tvbox.osc.pin.image.PosterResolver.resolve(posterPath, backdropPath, "");
    }
}
