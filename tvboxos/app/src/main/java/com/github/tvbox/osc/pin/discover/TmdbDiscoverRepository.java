package com.github.tvbox.osc.pin.discover;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.local.LocalFilterQuery;
import com.github.tvbox.osc.pin.search.TmdbVideoItem;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private static final int ORIGIN_MEM_MAX = 2000;
    /** 「国外」详情补取阶段总时限，超时后未完成的条目保守保留（别漏掉）。 */
    private static final long ORIGIN_PHASE_TIMEOUT_MS = 15000L;
    /** origin_country 详情请求失败短时负缓存，避免重复请求风暴；失败仍保守保留条目。 */
    private static final long ORIGIN_NEG_TTL_MS = TimeUnit.SECONDS.toMillis(30);
    /** M7：单次 runPage 最多连拉的网络页 / 总耗时上限，超出交付已取条目并允许下次触底续拉。 */
    private static final int MAX_NETWORK_PAGES_PER_CALL = 20;
    private static final long RUN_PAGE_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(60);

    private static final ExecutorService DISCOVER_IO = daemonSingle("tmdb-discover");
    /** 轻量 origin_country 详情请求固定 4 并发，避免瞬时大量请求。 */
    private static final ExecutorService ORIGIN_IO = daemonFixed(4, "tmdb-origin");

    private static final Object LOCK = new Object();
    private static final Object MEM_LOCK = new Object();
    private static final LinkedHashMap<String, MemJson> MEM_LRU =
            new LinkedHashMap<String, MemJson>(16, 0.75f, true);
    private static final LinkedHashMap<String, List<String>> ORIGIN_LRU =
            new LinkedHashMap<String, List<String>>(64, 0.75f, true);
    private static final LinkedHashMap<String, Long> ORIGIN_NEG_LRU =
            new LinkedHashMap<String, Long>(64, 0.75f, true);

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

    /** 取消在途请求并作废旧游标（筛选条件变更 / 下拉刷新 / 页面销毁时调用）。 */
    public static void cancel() {
        synchronized (LOCK) {
            cancelLocked();
        }
    }

    private static void cancelLocked() {
        epoch++;
        cursor = null;
        Thread t = worker;
        if (t != null && t != Thread.currentThread()) {
            try {
                t.interrupt();
            } catch (Throwable ignored) {
            }
        }
    }

    /** M8：清内存页缓存与 origin 负缓存（下拉刷新 / 筛选条件变更时调用，避免刷新仍见旧页）。 */
    public static void invalidate() {
        synchronized (MEM_LOCK) {
            MEM_LRU.clear();
            ORIGIN_NEG_LRU.clear();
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
            } else if (cursor == null || !cursor.signature.equals(query.signature())) {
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
                JSONObject json = memGet(c.signature + "|p" + tmdbPage);
                if (json == null) {
                    json = TmdbClient.discover(c.query.path, c.query.params(tmdbPage));
                    memPut(c.signature + "|p" + tmdbPage, json);
                }
                if (!isCurrent(myEpoch)) return;
                DiscoverParser.Page parsed = DiscoverParser.parse(json, c.query, c.seenIds);
                int rawCount = json.optJSONArray("results") == null
                        ? 0 : json.optJSONArray("results").length();
                c.onPage(tmdbPage, parsed.totalPages, rawCount);
                if (c.query.requiresOriginCountry() && !parsed.items.isEmpty()) {
                    try {
                        fillOriginCountries(parsed.items, c.query.movie, myEpoch);
                    } catch (Throwable ignored) {
                        // 详情补取异常不得清空已 accept 的项，保守保留（别漏掉）
                    }
                    if (!isCurrent(myEpoch)) return;
                }
                for (TmdbVideoItem item : parsed.items) {
                    if (DiscoverParser.accept(item, c.query)) {
                        c.buffer.addLast(item);
                    } else {
                        c.seenIds.remove(DiscoverParser.keyOf(item));
                    }
                }
            }
            c.drain(out, limit - out.size());
        } catch (PinException pe) {
            error = pe;
            restoreOut(c, out);
        } catch (Throwable th) {
            error = new PinException("筛选加载失败", th, true);
            restoreOut(c, out);
        } finally {
            worker = null;
        }
        if (!isCurrent(myEpoch)) return;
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

    /**
     * 任何需要客户端国家校验的 query（单国 / 华语 / 欧美 / 国外 / 其它）逐条补取 origin_country：
     * 电影 discover 不带该字段，TV 仅在自带数组缺失时补取；
     * 请求失败 / 超时 / 无数据时保守保留，遵循「别漏掉」，并对失败结果做 30s 负缓存。
     */
    private static void fillOriginCountries(List<TmdbVideoItem> items, boolean movie, long myEpoch) {
        List<Future<?>> futures = new ArrayList<>();
        long deadline = System.currentTimeMillis() + ORIGIN_PHASE_TIMEOUT_MS;
        for (int i = 0; i < items.size(); i++) {
            final TmdbVideoItem item = items.get(i);
            if (item == null || item.tmdbId <= 0) continue;
            if (item.originCountry != null && !item.originCountry.isEmpty()) continue;
            String key = (movie ? "movie" : "tv") + ":" + item.tmdbId;
            List<String> cached = originMemGet(key);
            if (cached != null && !cached.isEmpty()) {
                item.originCountry = cached;
                continue;
            }
            if (originNegActive(key)) continue; // 30s 负缓存：保留空列表 → accept() 保守保留
            final long id = item.tmdbId;
            final boolean isMovie = movie;
            final String cacheKey = key;
            futures.add(ORIGIN_IO.submit(new Runnable() {
                @Override
                public void run() {
                    if (!isCurrent(myEpoch)) return;
                    try {
                        List<String> codes = TmdbClient.originCountry(id, isMovie);
                        if (codes != null && !codes.isEmpty()) {
                            item.originCountry = codes;
                            originMemPut(cacheKey, codes);
                            originMemRemoveNeg(cacheKey);
                        } else {
                            originMemPutNeg(cacheKey);
                        }
                    } catch (Throwable ignored) {
                        // 请求失败/无数据：保留空列表 → accept() 保守保留该条目，并短时负缓存
                        originMemPutNeg(cacheKey);
                    }
                }
            }));
        }
        for (Future<?> f : futures) {
            if (!isCurrent(myEpoch)) {
                cancelFutures(futures);
                return;
            }
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0) {
                cancelFutures(futures);
                return;
            }
            try {
                f.get(remain, TimeUnit.MILLISECONDS);
            } catch (TimeoutException te) {
                cancelFutures(futures);
                return;
            } catch (Throwable ignored) {
                // 单条失败不影响其它条目
            }
        }
    }

    private static void cancelFutures(List<Future<?>> futures) {
        for (Future<?> f : futures) {
            try {
                f.cancel(true);
            } catch (Throwable ignored) {
            }
        }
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

    private static List<String> originMemGet(String key) {
        synchronized (MEM_LOCK) {
            return ORIGIN_LRU.get(key);
        }
    }

    private static void originMemPut(String key, List<String> codes) {
        if (codes == null || codes.isEmpty()) return;
        synchronized (MEM_LOCK) {
            if (ORIGIN_LRU.size() >= ORIGIN_MEM_MAX) {
                Map.Entry<String, List<String>> oldest = ORIGIN_LRU.entrySet().iterator().next();
                if (oldest != null) ORIGIN_LRU.remove(oldest.getKey());
            }
            ORIGIN_LRU.put(key, codes);
        }
    }

    private static boolean originNegActive(String key) {
        synchronized (MEM_LOCK) {
            Long expireAt = ORIGIN_NEG_LRU.get(key);
            if (expireAt == null) return false;
            if (System.currentTimeMillis() > expireAt) {
                ORIGIN_NEG_LRU.remove(key);
                return false;
            }
            return true;
        }
    }

    private static void originMemPutNeg(String key) {
        synchronized (MEM_LOCK) {
            if (ORIGIN_NEG_LRU.size() >= ORIGIN_MEM_MAX) {
                Map.Entry<String, Long> oldest = ORIGIN_NEG_LRU.entrySet().iterator().next();
                if (oldest != null) ORIGIN_NEG_LRU.remove(oldest.getKey());
            }
            ORIGIN_NEG_LRU.put(key, System.currentTimeMillis() + ORIGIN_NEG_TTL_MS);
        }
    }

    private static void originMemRemoveNeg(String key) {
        synchronized (MEM_LOCK) {
            ORIGIN_NEG_LRU.remove(key);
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
