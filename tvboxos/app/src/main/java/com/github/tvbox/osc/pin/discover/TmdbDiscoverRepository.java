package com.github.tvbox.osc.pin.discover;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.local.LocalFilterQuery;
import com.github.tvbox.osc.pin.search.TmdbVideoItem;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * TMDB discover 筛选仓库：独立后台单线程 + 代际取消 + LRU 缓存 + 主线程回调。
 *
 * <p>分页「别漏掉」：游标从 tmdbPage=1 连续拉页，经客户端谓词与 seenIds 去重后入 buffer，
 * 直到 buffer ≥ 一页（{@link LocalFilterQuery#PAGE_LIMIT}）或服务端耗尽 / 500 页上限；
 * 下次 UI 页先消费 buffer 再续拉。终点仅由「服务端耗尽且 buffer 空」判定，
 * 绝不用 total_pages 判空（它是未过滤总量）。断网/TMDB 失败只回调错误，<b>不回退本地库口径</b>。</p>
 */
public final class TmdbDiscoverRepository {

    public interface Callback {
        void onPage(PageResult result, PinException error);
    }

    /** 单次 UI 页交付结果。 */
    public static final class PageResult {
        public final List<TmdbVideoItem> items;
        /** 服务端耗尽且 buffer 为空（真正终点）。 */
        public final boolean exhausted;
        /** 命中 500 页上限。 */
        public final boolean hitPageCap;

        PageResult(List<TmdbVideoItem> items, boolean exhausted, boolean hitPageCap) {
            this.items = items;
            this.exhausted = exhausted;
            this.hitPageCap = hitPageCap;
        }
    }

    private static final int MEM_MAX = 64;
    private static final long MEM_TTL_MS = TimeUnit.MINUTES.toMillis(10);
    private static final int DETAIL_MEM_MAX = 2000;
    /** 详情事实缓存 TTL（过期后从 30 天磁盘缓存或网络重读，避免长期驻留无过期数据）。 */
    private static final long DETAIL_TTL_MS = TimeUnit.MINUTES.toMillis(10);
    /** 详情补取阶段总时限（4 并发 / 15s 上限），超时后未完成条目按严格动画谓词剔除。 */
    private static final long ORIGIN_PHASE_TIMEOUT_MS = 15000L;
    /** 详情请求真实失败 / genres 缺失的短时负缓存，避免重复请求风暴；30s 后允许重取。 */
    private static final long ORIGIN_NEG_TTL_MS = TimeUnit.SECONDS.toMillis(30);
    /** 主动取消后 join 在途详情任务的等待上限，确保无任务再写回 item。 */
    private static final long CANCEL_JOIN_TIMEOUT_MS = 2000L;
    /** M7：单次 runPage 最多连拉的网络页 / 总耗时上限，超出交付已取条目并允许下次触底续拉。 */
    private static final int MAX_NETWORK_PAGES_PER_CALL = 20;
    private static final long RUN_PAGE_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(60);

    private static final ExecutorService DISCOVER_IO = daemonSingle("tmdb-discover");
    /** 轻量详情（origin_country + genres）请求固定 4 并发，避免瞬时大量请求。 */
    private static final ExecutorService ORIGIN_IO = daemonFixed(4, "tmdb-origin");

    private static final Object LOCK = new Object();
    private static final Object MEM_LOCK = new Object();
    /** item 字段写回与 runPage 严格 accept 之间的同步锁，消除取消/超时写回竞态。 */
    private static final Object ITEM_LOCK = new Object();
    private static final LinkedHashMap<String, MemJson> MEM_LRU =
            new LinkedHashMap<String, MemJson>(16, 0.75f, true);
    private static final LinkedHashMap<String, DetailCache> DETAIL_LRU =
            new LinkedHashMap<String, DetailCache>(64, 0.75f, true);
    private static final LinkedHashMap<String, Long> DETAIL_NEG_LRU =
            new LinkedHashMap<String, Long>(64, 0.75f, true);
    /** 正在执行 detailFacts 的 ORIGIN_IO 线程，取消时主动 cancel 其 OkHttp Call。 */
    private static final Set<Thread> DETAIL_WORKERS =
            Collections.newSetFromMap(new ConcurrentHashMap<Thread, Boolean>());

    private static long epoch = 0;
    private static DiscoverCursor cursor;
    private static volatile Thread worker;

    private TmdbDiscoverRepository() {
    }

    private static ExecutorService daemonSingle(final String name) {
        return Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, name);
                t.setDaemon(true);
                return t;
            }
        });
    }

    private static ExecutorService daemonFixed(final int n, final String prefix) {
        return Executors.newFixedThreadPool(n, new ThreadFactory() {
            private int idx = 0;

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, prefix + "-" + (++idx));
                t.setDaemon(true);
                return t;
            }
        });
    }

    private static final class MemJson {
        final JSONObject json;
        final long expireAt;

        MemJson(JSONObject json, long expireAt) {
            this.json = json;
            this.expireAt = expireAt;
        }
    }

    private static final class DetailCache {
        final TmdbClient.DetailFacts facts;
        final long expireAt;

        DetailCache(TmdbClient.DetailFacts facts, long expireAt) {
            this.facts = facts;
            this.expireAt = expireAt;
        }
    }

    /** 取消在途请求并作废旧游标（筛选条件变更 / 下拉刷新 / 页面销毁时调用）。 */
    public static void cancel() {
        synchronized (LOCK) {
            cancelLocked();
        }
    }

    private static void cancelLocked() {
        epoch++;
        cursor = null;
        // 主动 cancel 所有在途详情请求（OkHttp execute() 不响应 interrupt）
        TmdbClient.cancelCalls(new ArrayList<Thread>(DETAIL_WORKERS));
        Thread t = worker;
        if (t != null && t != Thread.currentThread()) {
            TmdbClient.cancelCall(t);
            try {
                t.interrupt();
            } catch (Throwable ignored) {
            }
        }
    }

    /** M8：清内存页缓存、详情事实缓存与详情负缓存（下拉刷新 / 筛选条件变更时调用，避免刷新仍见旧页）。 */
    public static void invalidate() {
        synchronized (MEM_LOCK) {
            MEM_LRU.clear();
            DETAIL_LRU.clear();
            DETAIL_NEG_LRU.clear();
        }
    }

    /**
     * 请求一页 UI 结果。
     *
     * @param uiPage 1-based UI 页码（1 或筛选变更时强制重建游标）
     */
    public static void nextPage(final DiscoverQuery query, final int uiPage, final Callback cb) {
        if (query == null || cb == null) return;
        final long myEpoch;
        final DiscoverCursor myCursor;
        synchronized (LOCK) {
            if (uiPage <= 1) {
                cancelLocked();
                cursor = new DiscoverCursor(query);
            } else if (cursor == null) {
                // 其它实例 cancel() 作废了全局游标：回调取消异常复位 loading，不误报错误
                postCanceled(cb);
                return;
            } else if (!cursor.signature.equals(query.signature())) {
                post(cb, null, new PinException("筛选条件已更新，请重试", false, 0));
                return;
            }
            myEpoch = epoch;
            myCursor = cursor;
        }
        if (query.impossible) {
            post(cb, new PageResult(new ArrayList<TmdbVideoItem>(), true, false), null);
            return;
        }
        DISCOVER_IO.execute(new Runnable() {
            @Override
            public void run() {
                runPage(myEpoch, myCursor, cb);
            }
        });
    }

    private static boolean isCurrent(long epochValue) {
        synchronized (LOCK) {
            return epochValue == epoch && cursor != null;
        }
    }

    private static void runPage(final long myEpoch, final DiscoverCursor c, final Callback cb) {
        worker = Thread.currentThread();
        // 清理上一次 cancel 可能残留的中断标记
        Thread.interrupted();
        if (!isCurrent(myEpoch)) {
            worker = null;
            postCanceled(cb);
            return;
        }
        List<TmdbVideoItem> out = new ArrayList<>();
        PinException error = null;
        long deadline = System.currentTimeMillis() + RUN_PAGE_TIMEOUT_MS;
        int fetchedPages = 0;
        try {
            int limit = LocalFilterQuery.PAGE_LIMIT;
            while (out.size() < limit && isCurrent(myEpoch)
                    && fetchedPages < MAX_NETWORK_PAGES_PER_CALL
                    && System.currentTimeMillis() < deadline) {
                c.drain(out, limit - out.size());
                if (out.size() >= limit) break;
                if (!c.canFetchMore()) break;
                fetchedPages++;
                int tmdbPage = c.tmdbPage;
                DiscoverQuery cq = c.activeQuery;
                String cacheKey = cq.signature() + "|p" + tmdbPage;
                JSONObject json = memGet(cacheKey);
                if (json == null) {
                    json = TmdbClient.discover(cq.path, cq.params(tmdbPage));
                    memPut(cacheKey, json);
                }
                if (!isCurrent(myEpoch)) {
                    postCanceled(cb);
                    return;
                }
                int rawCount = json.optJSONArray("results") == null
                        ? 0 : json.optJSONArray("results").length();
                // v3.1.20：首屏（TMDB 第 1 页）严格票数门槛下服务端无结果 → 降一档用同一页重查一次；
                // 游标 activeQuery 换为降级门槛并沿用至后续页，避免翻页中途门槛跳动
                if (rawCount == 0 && tmdbPage == 1 && !c.relaxed && c.relaxVoteCount()) {
                    continue;
                }
                DiscoverParser.Page parsed = DiscoverParser.parse(json, cq, c.seenIds);
                c.onPage(tmdbPage, parsed.totalPages, rawCount);
                if (needsDetailFill(cq) && !parsed.items.isEmpty()) {
                    try {
                        fillDetails(parsed.items, cq, myEpoch);
                    } catch (Throwable ignored) {
                        // 详情补取异常：后续 accept 严格剔除 genre_ids 仍缺失的条目，国家维度仍保守保留
                    }
                }
                // 与详情写回同锁；fillDetails 已 join 全部 futures，此处不会再有并发写回
                synchronized (ITEM_LOCK) {
                    if (!isCurrent(myEpoch)) {
                        postCanceled(cb);
                        return;
                    }
                    for (TmdbVideoItem item : parsed.items) {
                        // 详情补取后二次 accept：动画严格优先，genre_ids 缺失/补取失败者不进 buffer 且从 seenIds 清除
                        if (DiscoverParser.accept(item, cq)) {
                            c.buffer.addLast(item);
                        } else {
                            c.seenIds.remove(DiscoverParser.keyOf(item));
                        }
                    }
                }
            }
            c.drain(out, limit - out.size());
        } catch (PinException pe) {
            error = pe.canceled ? null : pe;
            if (!pe.canceled) restoreOut(c, out);
        } catch (Throwable th) {
            error = new PinException("筛选加载失败", th, true);
            restoreOut(c, out);
        } finally {
            worker = null;
        }
        if (!isCurrent(myEpoch)) {
            postCanceled(cb);
            return;
        }
        if (error != null && error.canceled) {
            postCanceled(cb);
            return;
        }
        // M3：失败时 out 已回插 buffer，不交付结果，由下次触底/下拉重试先消费，不重复不遗漏
        post(cb, error == null
                ? new PageResult(out, c.atEnd(), c.hitPageCap)
                : new PageResult(new ArrayList<TmdbVideoItem>(), c.atEnd(), c.hitPageCap), error);
    }

    /** M3：异常时把已 drain 的 out 按原顺序回插 buffer 前端，并恢复 seenIds。 */
    private static void restoreOut(DiscoverCursor c, List<TmdbVideoItem> out) {
        if (c == null || out == null || out.isEmpty()) return;
        for (int i = out.size() - 1; i >= 0; i--) {
            TmdbVideoItem item = out.get(i);
            if (item == null) continue;
            c.buffer.addFirst(item);
            c.seenIds.add(DiscoverParser.keyOf(item));
        }
        for (TmdbVideoItem item : c.buffer) {
            if (item != null) c.seenIds.add(DiscoverParser.keyOf(item));
        }
    }

    /** 是否需要补取详情（客户端国家校验 / 动画位校验，后者用于 genre_ids 缺失时按详情 genres 再判定）。 */
    private static boolean needsDetailFill(DiscoverQuery query) {
        return query.requiresOriginCountry()
                || query.animationMode == 0 || query.animationMode == 1;
    }

    /**
     * 对缺失 origin_country / genre_ids 的条目逐条补取同一份轻量详情：
     * 电影 discover 不带 origin_country，TV 仅在自带数组缺失时补取；
     * genre_ids 缺失时按详情 genres 兜底判定动画。
     * <p>线程安全契约：网络返回后再校验 epoch，写回 item 与缓存均持 {@link #ITEM_LOCK}；
     * 取消主动 cancel OkHttp Call，取消异常不写负缓存；方法返回前 join 全部 futures，
     * 保证 runPage 严格 accept 不会再与写回竞态。国家维度失败/超时仍保守保留（「别漏掉」），
     * 动画维度若详情失败或为空由二次 accept 严格丢弃；真实失败/genres 缺失仅 30s 短时负缓存。</p>
     */
    private static void fillDetails(List<TmdbVideoItem> items, DiscoverQuery query, long myEpoch) {
        final boolean movie = query.movie;
        final boolean needCountry = query.requiresOriginCountry();
        final boolean needGenre = query.animationMode == 0 || query.animationMode == 1;
        List<Future<?>> futures = new ArrayList<>();
        long deadline = System.currentTimeMillis() + ORIGIN_PHASE_TIMEOUT_MS;
        for (int i = 0; i < items.size(); i++) {
            final TmdbVideoItem item = items.get(i);
            if (item == null || item.tmdbId <= 0) continue;
            final boolean wantCountry = needCountry && isEmpty(item.originCountry);
            final boolean wantGenre = needGenre && isEmpty(item.genreIds);
            if (!wantCountry && !wantGenre) continue;
            String key = (movie ? "movie" : "tv") + ":" + item.tmdbId;
            TmdbClient.DetailFacts cached = detailMemGet(key);
            if (cached != null) {
                synchronized (ITEM_LOCK) {
                    if (!isCurrent(myEpoch)) return;
                    applyFacts(item, cached, wantCountry, wantGenre);
                }
                continue;
            }
            if (detailNegActive(key)) continue; // 30s 短时负缓存：到期后允许重取，不永久阻断国家/动画补取
            final long id = item.tmdbId;
            final String cacheKey = key;
            futures.add(ORIGIN_IO.submit(new Runnable() {
                @Override
                public void run() {
                    final Thread self = Thread.currentThread();
                    DETAIL_WORKERS.add(self);
                    try {
                        if (!isCurrent(myEpoch)) return;
                        TmdbClient.DetailFacts facts;
                        try {
                            facts = TmdbClient.detailFacts(id, movie);
                        } catch (PinException pe) {
                            // 区分取消与真实失败：取消绝不写负缓存，避免续页跳过补取连国家维度也漏片
                            if (!pe.canceled && isCurrent(myEpoch)) detailMemPutNeg(cacheKey);
                            return;
                        } catch (Throwable ignored) {
                            if (isCurrent(myEpoch)) detailMemPutNeg(cacheKey);
                            return;
                        }
                        // 网络返回后再校验代际，与 runPage 严格 accept 同锁写回
                        synchronized (ITEM_LOCK) {
                            if (!isCurrent(myEpoch)) return;
                            if (facts == null || (facts.originCountry.isEmpty() && facts.genreIds.isEmpty())) {
                                detailMemPutNeg(cacheKey);
                                return;
                            }
                            applyFacts(item, facts, wantCountry, wantGenre);
                            if (facts.genreIds.isEmpty()) {
                                // 有国家无 genres：不入长期 LRU，短时负缓存后允许重取
                                detailMemPutNeg(cacheKey);
                            } else {
                                detailMemPut(cacheKey, facts);
                                detailMemRemoveNeg(cacheKey);
                            }
                        }
                    } finally {
                        DETAIL_WORKERS.remove(self);
                    }
                }
            }));
        }
        boolean canceled = false;
        for (Future<?> f : futures) {
            if (canceled || !isCurrent(myEpoch) || System.currentTimeMillis() >= deadline) {
                cancelFutures(futures);
                canceled = true;
            } else {
                long remain = deadline - System.currentTimeMillis();
                try {
                    f.get(remain, TimeUnit.MILLISECONDS);
                } catch (TimeoutException te) {
                    cancelFutures(futures);
                    canceled = true;
                } catch (Throwable ignored) {
                    // 单条失败不影响其它条目
                }
            }
        }
        if (canceled) {
            // 主动 cancel OkHttp Call 后有限 join，确保返回后无任务再写 item
            for (Future<?> f : futures) {
                try {
                    f.get(CANCEL_JOIN_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void applyFacts(TmdbVideoItem item, TmdbClient.DetailFacts facts,
                                   boolean wantCountry, boolean wantGenre) {
        if (wantCountry && isEmpty(item.originCountry)) {
            item.originCountry = new ArrayList<>(facts.originCountry);
        }
        if (wantGenre && isEmpty(item.genreIds)) {
            item.genreIds = new ArrayList<>(facts.genreIds);
        }
    }

    private static boolean isEmpty(List<?> list) {
        return list == null || list.isEmpty();
    }

    private static void cancelFutures(List<Future<?>> futures) {
        TmdbClient.cancelCalls(new ArrayList<Thread>(DETAIL_WORKERS));
        for (Future<?> f : futures) {
            try {
                f.cancel(true);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void postCanceled(final Callback cb) {
        if (cb == null) return;
        post(cb, null, PinException.canceled());
    }

    private static void post(final Callback cb, final PageResult result, final PinException error) {
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onPage(result, error);
            }
        });
    }

    private static JSONObject memGet(String key) {
        synchronized (MEM_LOCK) {
            MemJson e = MEM_LRU.get(key);
            if (e == null) return null;
            if (System.currentTimeMillis() > e.expireAt) {
                MEM_LRU.remove(key);
                return null;
            }
            return e.json;
        }
    }

    private static void memPut(String key, JSONObject json) {
        if (json == null) return;
        synchronized (MEM_LOCK) {
            if (MEM_LRU.size() >= MEM_MAX) {
                Map.Entry<String, MemJson> oldest = MEM_LRU.entrySet().iterator().next();
                if (oldest != null) MEM_LRU.remove(oldest.getKey());
            }
            MEM_LRU.put(key, new MemJson(json, System.currentTimeMillis() + MEM_TTL_MS));
        }
    }

    private static TmdbClient.DetailFacts detailMemGet(String key) {
        synchronized (MEM_LOCK) {
            DetailCache e = DETAIL_LRU.get(key);
            if (e == null) return null;
            if (System.currentTimeMillis() > e.expireAt) {
                DETAIL_LRU.remove(key);
                return null;
            }
            return e.facts;
        }
    }

    private static void detailMemPut(String key, TmdbClient.DetailFacts facts) {
        // 仅有国家而无 genres 的 facts 不得进长期缓存，否则后续页永久跳过补取并被严格动画谓词丢弃
        if (facts == null || facts.genreIds.isEmpty()) return;
        synchronized (MEM_LOCK) {
            if (DETAIL_LRU.size() >= DETAIL_MEM_MAX) {
                Map.Entry<String, DetailCache> oldest = DETAIL_LRU.entrySet().iterator().next();
                if (oldest != null) DETAIL_LRU.remove(oldest.getKey());
            }
            DETAIL_LRU.put(key, new DetailCache(facts, System.currentTimeMillis() + DETAIL_TTL_MS));
        }
    }

    private static boolean detailNegActive(String key) {
        synchronized (MEM_LOCK) {
            Long expireAt = DETAIL_NEG_LRU.get(key);
            if (expireAt == null) return false;
            if (System.currentTimeMillis() > expireAt) {
                DETAIL_NEG_LRU.remove(key);
                return false;
            }
            return true;
        }
    }

    private static void detailMemPutNeg(String key) {
        synchronized (MEM_LOCK) {
            if (DETAIL_NEG_LRU.size() >= DETAIL_MEM_MAX) {
                Map.Entry<String, Long> oldest = DETAIL_NEG_LRU.entrySet().iterator().next();
                if (oldest != null) DETAIL_NEG_LRU.remove(oldest.getKey());
            }
            DETAIL_NEG_LRU.put(key, System.currentTimeMillis() + ORIGIN_NEG_TTL_MS);
        }
    }

    private static void detailMemRemoveNeg(String key) {
        synchronized (MEM_LOCK) {
            DETAIL_NEG_LRU.remove(key);
        }
    }

    /** 面向用户的友好错误文案（不输出 token/URL，提示重试，不回退本地库）。 */
    public static String friendlyMessage(PinException e) {
        if (!TmdbClient.available()) return "未配置 TMDB 凭据，请在设置中填写";
        if (e == null) return "筛选加载失败，请稍后重试";
        int code = e.httpCode;
        if (code == 429) return "请求过于频繁，请稍后重试";
        if (code >= 500) return "TMDB 服务异常，请稍后重试";
        if (code == 401 || code == 403) return "TMDB 凭据无效，请检查设置";
        if (code >= 400) return "筛选请求失败（HTTP " + code + "），请稍后重试";
        if (e.retryable) return "网络异常，请检查网络后重试";
        return "筛选加载失败，请稍后重试";
    }
}
