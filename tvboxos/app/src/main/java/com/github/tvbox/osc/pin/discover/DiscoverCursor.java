package com.github.tvbox.osc.pin.discover;

import com.github.tvbox.osc.pin.search.TmdbVideoItem;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Discover 分页游标：跨多次 UI 翻页累积 TMDB 网络页，经客户端谓词与 seenIds 去重后
 * 填充 buffer，UI 每页先消费 buffer 再续拉，保证不重复不遗漏。
 *
 * <p>终点只能由「服务端耗尽（results 空或达到 min(totalPages, 500)）且 buffer 为空」判定；
 * total_pages 是未过滤总量，不能用来提前判空（尤其「国外」过滤后）。</p>
 */
public final class DiscoverCursor {

    /** TMDB discover 最大可翻页数保护。 */
    public static final int MAX_NETWORK_PAGES = 500;

    /** 界面侧重建的严格查询（signature 基准，始终与实际筛选状态一致）。 */
    public final DiscoverQuery query;
    /** 当前实际生效查询：首屏空结果降级后会换成更低票数门槛的副本，后续页沿用。 */
    public DiscoverQuery activeQuery;
    /** 基准查询签名（不因降级变化，供仓库校验界面筛选条件是否变更）。 */
    public final String signature;
    /** 是否已触发过投票数门槛降级。 */
    public boolean relaxed;
    /** 下一页要请求的 TMDB page（从 1 开始）。 */
    public int tmdbPage = 1;
    /** 已通过客户端谓词、尚未交付 UI 的条目。 */
    public final ArrayDeque<TmdbVideoItem> buffer = new ArrayDeque<>();
    /** 已接受条目的去重集合（mediaType + ":" + tmdbId）。 */
    public final Set<String> seenIds = new HashSet<>();
    /** 服务端已耗尽（results 空 / 达到页数上限），但 buffer 可能仍有余量。 */
    public boolean serverExhausted;
    /** 是否撞到 500 页上限（用于提示「没有更多了」）。 */
    public boolean hitPageCap;
    private int maxTmdbPage = MAX_NETWORK_PAGES;
    private boolean totalPagesSeen;

    public DiscoverCursor(DiscoverQuery query) {
        this.query = query;
        this.activeQuery = query;
        this.signature = query == null ? "" : query.signature();
    }

    /**
     * v3.1.20：首屏（TMDB 第 1 页）严格门槛下服务端无结果时，降一档到 emergency 门槛重查一次。
     * 仅在未降级且 fallback 门槛确实更低时返回 true；降级后 {@link #activeQuery} 生效并沿用至后续页。
     */
    public boolean relaxVoteCount() {
        if (relaxed || activeQuery == null) return false;
        int fallback = activeQuery.fallbackVoteCountGte;
        if (fallback <= 0 || fallback >= activeQuery.voteCountGte) return false;
        activeQuery = activeQuery.withVoteCountGte(fallback);
        relaxed = true;
        return true;
    }

    public boolean canFetchMore() {
        return !serverExhausted && tmdbPage <= maxTmdbPage && tmdbPage <= MAX_NETWORK_PAGES;
    }

    public boolean bufferEmpty() {
        return buffer.isEmpty();
    }

    /** 服务端耗尽且 buffer 已消费完 → 真正终点。 */
    public boolean atEnd() {
        return buffer.isEmpty() && !canFetchMore();
    }

    /** 从 buffer 取出最多 n 条（保持 TMDB 顺序）。 */
    public void drain(List<TmdbVideoItem> out, int n) {
        for (int i = 0; i < n && !buffer.isEmpty(); i++) {
            out.add(buffer.pollFirst());
        }
    }

    /**
     * 一页 TMDB 结果落地后的游标推进。
     *
     * @param fetchedPage 本次请求的 TMDB 页码
     * @param totalPages  服务端 total_pages（未过滤总量，仅用于 500 页上限保护）
     * @param resultCount 服务端 results 原始条数
     */
    public void onPage(int fetchedPage, int totalPages, int resultCount) {
        // 不因 total_pages 判空；仅用它收紧网络页上限，且单调取最大值防实时波动漏页
        if (totalPages > 0) {
            int ceiling = Math.min(totalPages, MAX_NETWORK_PAGES);
            if (!totalPagesSeen || ceiling > maxTmdbPage) {
                maxTmdbPage = ceiling;
                totalPagesSeen = true;
            }
        }
        tmdbPage = fetchedPage + 1;
        if (resultCount <= 0) {
            serverExhausted = true;
        }
        if (tmdbPage > MAX_NETWORK_PAGES) {
            hitPageCap = true;
            serverExhausted = true;
        } else if (tmdbPage > maxTmdbPage) {
            serverExhausted = true;
        }
    }
}
