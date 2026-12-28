package com.github.tvbox.osc.pin.discover;

import com.github.tvbox.osc.pin.local.FilterMaps;
import com.github.tvbox.osc.pin.search.TmdbSearchParser;
import com.github.tvbox.osc.pin.search.TmdbVideoItem;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * TMDB discover JSON → {@link TmdbVideoItem} + 客户端谓词（评分桶 / 国家地区精确校验 / 动画位校验 / 去重）。
 *
 * <p>服务端 {@code with_origin_country} 仅作粗筛（实际可命中联合出品国），
 * 最终以客户端 {@code origin_country} 精确判定为准；电影 discover 不带该字段时由
 * {@link com.github.tvbox.osc.pin.tmdb.TmdbClient#detailFacts} 补取。</p>
 *
 * <p><b>动画严格优先于「别漏掉」</b>：{@link #parse} 阶段对 {@code genre_ids} 缺失的候选项先保留
 * 进入详情补取，{@link #accept} 严格校验时若仍缺失则一律丢弃；国家维度仍维持「别漏掉」保守策略。</p>
 */
public final class DiscoverParser {

    /** TMDB 动画 genre id（电影与剧集共用）。 */
    public static final int GENRE_ANIMATION = 16;

    private static final Set<String> CN_COUNTRIES;
    /** FilterMaps.COUNTRY_CODES 中前 31 个已知国家（不含「其它」），用于「其它」地区客户端判定。 */
    private static final Set<String> KNOWN_COUNTRIES;

    static {
        Set<String> cn = new HashSet<>();
        cn.add("CN");
        cn.add("HK");
        cn.add("TW");
        CN_COUNTRIES = Collections.unmodifiableSet(cn);

        Set<String> known = new HashSet<>();
        for (String code : FilterMaps.COUNTRY_CODES) {
            if (code == null || code.isEmpty() || "OTHER".equals(code)) continue;
            known.add(code);
        }
        KNOWN_COUNTRIES = Collections.unmodifiableSet(known);
    }

    private DiscoverParser() {
    }

    /** 单页解析结果（候选条目 + 服务端 total_pages，仅作 500 页上限保护）。 */
    public static final class Page {
        public final List<TmdbVideoItem> items = new ArrayList<>();
        public int totalPages;
    }

    /**
     * 解析 discover results：复用 {@link TmdbSearchParser#parseVideo} 口径（含 origin_country /
     * genre_ids 透传）；去重（mediaType + tmdbId）与评分桶谓词在此先执行，
     * {@code genre_ids} 缺失的候选项用 {@link #acceptBeforeDetails} 先保留进入详情补取，
     * 补取后再由 {@link #accept} 严格判定。
     */
    public static Page parse(JSONObject json, DiscoverQuery query, Set<String> seenIds) {
        Page page = new Page();
        if (json == null || query == null) return page;
        page.totalPages = json.optInt("total_pages", 0);
        JSONArray results = json.optJSONArray("results");
        if (results == null) return page;
        String mediaType = query.movie ? "movie" : "tv";
        for (int i = 0; i < results.length(); i++) {
            JSONObject o = results.optJSONObject(i);
            if (o == null) continue;
            TmdbVideoItem v = TmdbSearchParser.parseVideo(o, mediaType);
            if (v == null) continue;
            String key = keyOf(v);
            if (seenIds.contains(key)) continue;
            if (!acceptBeforeDetails(v, query)) continue;
            seenIds.add(key);
            page.items.add(v);
        }
        return page;
    }

    /**
     * 详情补取前的候选谓词：与 {@link #accept} 同口径，但对 {@code genre_ids} 缺失的条目先放行，
     * 以便 {@code TmdbClient.detailFacts} 用详情 genres 兜底后再严格判定。
     */
    public static boolean acceptBeforeDetails(TmdbVideoItem item, DiscoverQuery query) {
        return accept(item, query, false);
    }

    /**
     * 客户端最终谓词（详情补取后调用）：评分桶左闭右开 + 动画严格校验（0 排除 16 / 1 必须含 16）+
     * 综艺归属/剔除 + 国家地区精确校验（单国/华语/欧美必须命中 origin_country，
     * 「国外」剔除 CN/HK/TW，「其它」剔除 31 国白名单）。
     * <p><b>动画严格优先</b>：{@code animationMode} 为 0/1 时，{@code genre_ids} 缺失或详情补取失败/为空
     * 一律丢弃，杜绝漏放动画片；国家维度仍维持「别漏掉」保守策略。</p>
     */
    public static boolean accept(TmdbVideoItem item, DiscoverQuery query) {
        return accept(item, query, true);
    }

    private static boolean accept(TmdbVideoItem item, DiscoverQuery query, boolean strictAnimation) {
        if (item == null || item.tmdbId <= 0 || query == null) return false;
        if (!matchScore(item.voteAvg, query.scoreBuckets)) return false;
        if (!matchVoteCount(item.voteCount, query.voteCountGte)) return false;
        if (isFutureRelease(item.releaseDate, query.asOfDate)) return false;
        if (!matchAnimation(item.genreIds, query.animationMode, strictAnimation)) return false;
        if (query.varietyChannel && !isVarietyGenre(item.genreIds)) return false;
        if (query.excludeVariety && hasVarietyGenre(item.genreIds)) return false;
        if (query.requiresOriginCountry() && !matchesRequiredCountry(item.originCountry, query.requiredCountryCodes)) {
            return false;
        }
        if (query.excludeCn && containsCn(item.originCountry)) return false;
        if (query.onlyOtherCountry && containsKnownCountry(item.originCountry)) return false;
        return true;
    }

    /** v3.1.20 票数门槛：低于 vote_count.gte 的冷门低票条目一律丢弃（threshold<=0 不生效）。 */
    private static boolean matchVoteCount(int voteCount, int minVoteCount) {
        return minVoteCount <= 0 || voteCount >= minVoteCount;
    }

    /**
     * v3.1.20 未上映/未播出兜底：条目自带首映/首播日期且晚于基准日（Asia/Shanghai 今天）→ 丢弃。
     * 日期缺失或格式异常时保守保留（服务端已按日期上限过滤）。
     */
    private static boolean isFutureRelease(String releaseDate, String asOfDate) {
        if (releaseDate == null || asOfDate == null) return false;
        String d = releaseDate.trim();
        String lim = asOfDate.trim();
        if (d.length() < 10 || lim.length() < 10) return false;
        return d.substring(0, 10).compareTo(lim.substring(0, 10)) > 0;
    }

    /**
     * 动画位校验：0=不含 16，1=必须含 16。
     * 严格模式下 {@code genre_ids} 缺失一律拒绝；详情补取前的候选阶段允许缺失进入补取。
     */
    private static boolean matchAnimation(List<Integer> ids, int mode, boolean strict) {
        if (mode != 0 && mode != 1) return true;
        if (ids == null || ids.isEmpty()) return !strict;
        boolean hasAnimation = hasGenre(ids, GENRE_ANIMATION);
        return mode == 1 ? hasAnimation : !hasAnimation;
    }

    private static boolean hasGenre(List<Integer> ids, int genreId) {
        if (ids == null) return false;
        for (Integer id : ids) {
            if (id != null && id == genreId) return true;
        }
        return false;
    }

    /** 指定国家/华语/欧美：origin_country 至少命中一个；为空/未知时保守保留（别漏掉）。 */
    private static boolean matchesRequiredCountry(List<String> codes, List<String> required) {
        if (required == null || required.isEmpty()) return true;
        if (codes == null || codes.isEmpty()) return true;
        for (String code : codes) {
            if (code == null) continue;
            String upper = code.trim().toUpperCase(Locale.ROOT);
            for (String want : required) {
                if (want != null && upper.equals(want.trim().toUpperCase(Locale.ROOT))) return true;
            }
        }
        return false;
    }

    /** 评分桶：6~7 / 7~8 / 8~9 / [9,10.1)，左闭右开。scoreBuckets=0 表示不限。 */
    public static boolean matchScore(double voteAvg, int scoreBuckets) {
        if (scoreBuckets == 0) return true;
        // NaN 与 <6 一律拒绝；避免 (int) Math.floor(NaN)=0 落入 6~7 桶
        if (!Double.isFinite(voteAvg) || !(voteAvg >= 6d)) return false;
        // bit0=6~7 / bit1=7~8 / bit2=8~9 / bit3=9+，需减去起点 6
        int bucket = (int) Math.floor(voteAvg) - 6;
        if (bucket > 3) bucket = 3;
        return (scoreBuckets & (1 << bucket)) != 0;
    }

    public static String keyOf(TmdbVideoItem item) {
        return item.mediaType + ":" + item.tmdbId;
    }

    /** 综艺频道归属校验；genre_ids 缺失时保守保留（别漏掉）。 */
    private static boolean isVarietyGenre(List<Integer> ids) {
        return ids == null || ids.isEmpty() || hasVarietyGenre(ids);
    }

    /** 电视剧频道兜底剔除：仅明确命中 10764/10767/10763 才剔除，缺失时保留。 */
    private static boolean hasVarietyGenre(List<Integer> ids) {
        if (ids == null) return false;
        for (Integer id : ids) {
            if (id != null && (id == 10764 || id == 10767 || id == 10763)) return true;
        }
        return false;
    }

    public static List<Integer> parseGenreIds(JSONArray arr) {
        List<Integer> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            int id = arr.optInt(i, 0);
            if (id > 0 && !out.contains(id)) out.add(id);
        }
        return out;
    }

    public static boolean containsCn(List<String> codes) {
        return containsAny(codes, CN_COUNTRIES);
    }

    /** 「其它」地区：origin_country 任一为 31 个已知国家则拒绝，空/未知则保留。 */
    public static boolean containsKnownCountry(List<String> codes) {
        return containsAny(codes, KNOWN_COUNTRIES);
    }

    private static boolean containsAny(List<String> codes, Set<String> set) {
        if (codes == null || codes.isEmpty()) return false;
        for (String c : codes) {
            if (c != null && set.contains(c.trim().toUpperCase(Locale.ROOT))) return true;
        }
        return false;
    }

    public static List<String> parseOriginCountry(JSONArray arr) {
        List<String> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String code = arr.optString(i, "");
            if (code == null) continue;
            String upper = code.trim().toUpperCase(Locale.ROOT);
            if (!upper.isEmpty() && !out.contains(upper)) out.add(upper);
        }
        return out;
    }
}
