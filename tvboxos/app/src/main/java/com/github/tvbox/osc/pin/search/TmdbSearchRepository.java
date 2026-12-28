package com.github.tvbox.osc.pin.search;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.pin.person.TmdbPersonClient;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.util.SeasonTitle;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * v3.1.4 TMDB 直搜仓库：单次 {@code /search/multi} page1 + 内存 LRU（64 项 / 10 分钟）。
 *
 * <p>审查 I2：搜索使用<b>独立单线程</b> daemon executor（{@code tmdb-search}），不再占用共享
 * {@link PinConfig#IO}（3 线程，供 MetaResolver/人物页/详情页/片库使用）；同一 {@code norm(query)}
 * 的在途请求合并（多回调共享一次网络请求），{@link #cancel(String)} 可标记取消并中断工作线程；
 * 线程为 daemon，进程存活期常驻、不阻塞退出。磁盘缓存复用 {@link TmdbClient#getJson(String, String)}
 * （30 天）；网络结果回调统一切主线程（{@link PinConfig#MAIN}）。失败不缓存；空结果只做 30 秒
 * 短 TTL 内存缓存（G7），方便立即重试。</p>
 *
 * <p>v3.1.18：带季查询（第X季 / X季 / S0X / Season X）两阶段——阶段 1 原词直搜并严格按季号过滤；
 * 若阶段 1 无影视结果，阶段 2 用基名再搜一次（{@code allowUnmarked=true}，无季条目只保留 tv），
 * 合并结果并在 {@link TmdbSearchResult#usedBaseFallback} 标记。内存缓存 key 仍为原 query 归一化值，
 * 磁盘缓存由 {@link TmdbClient#searchMulti(String, int)} 的 {@code multi:1:norm(query)} 自动按基名
 * 独立缓存，不会互相污染；阶段 2 前检查 {@code flight.cancelled} 支持在途取消。</p>
 */
public final class TmdbSearchRepository {

    public interface Callback {
        void onResult(TmdbSearchResult result, PinException error);
    }

    private static final int MEM_MAX = 64;
    private static final long MEM_TTL_MS = TimeUnit.MINUTES.toMillis(10);
    /** G7：空结果（含补查仍为空）只用 30s 短 TTL，避免 10 分钟内反复命中空缓存无法立即重试。 */
    private static final long EMPTY_TTL_MS = TimeUnit.SECONDS.toMillis(30);
    /** 成功但三类全空时补查一次 /search/person（治理 multi 偶发漏人），受同一回调/序号约束。 */
    private static final boolean FALLBACK_PERSON_WHEN_EMPTY = true;
    private static final LinkedHashMap<String, CacheEntry> MEM_LRU =
            new LinkedHashMap<String, CacheEntry>(16, 0.75f, true);

    /** I2：独立单线程 daemon，与共享 PinConfig.IO 隔离（常驻进程，不随 Activity 销毁）。 */
    private static final ExecutorService SEARCH_IO = Executors.newSingleThreadExecutor(
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "tmdb-search");
                    t.setDaemon(true);
                    return t;
                }
            });

    private static final Object INFLIGHT_LOCK = new Object();
    /** 在途请求：key = norm(query)+"|multi|1"（合并同 key 回调，供 cancel 定位）。 */
    private static final LinkedHashMap<String, InFlight> INFLIGHT =
            new LinkedHashMap<String, InFlight>();

    private TmdbSearchRepository() {
    }

    private static final class CacheEntry {
        final TmdbSearchResult value;
        final long expireAt;

        CacheEntry(TmdbSearchResult value, long expireAt) {
            this.value = value;
            this.expireAt = expireAt;
        }
    }

    private static final class InFlight {
        final String memKey;
        final ArrayList<Callback> callbacks = new ArrayList<Callback>();
        volatile boolean cancelled;
        volatile Thread thread;

        InFlight(String memKey) {
            this.memKey = memKey;
        }
    }

    /**
     * 异步搜索：命中内存 LRU 直接主线程回调；同 {@code norm(query)} 在途请求合并；否则提交到独立
     * 单线程 {@code tmdb-search} 请求并解析，结果回主线程。
     */
    public static void searchAsync(final String rawQuery, final Callback callback) {
        final String query = PinText.safe(rawQuery);
        if (TextUtils.isEmpty(query) || PinText.norm(query).isEmpty()) {
            post(callback, new TmdbSearchResult(), null);
            return;
        }
        final String memKey = PinText.norm(query) + "|multi|1";
        TmdbSearchResult mem = memGet(memKey);
        if (mem != null) {
            post(callback, mem, null);
            return;
        }
        final InFlight flight;
        synchronized (INFLIGHT_LOCK) {
            InFlight existing = INFLIGHT.get(memKey);
            if (existing != null) {
                if (callback != null) existing.callbacks.add(callback);
                return;
            }
            flight = new InFlight(memKey);
            if (callback != null) flight.callbacks.add(callback);
            INFLIGHT.put(memKey, flight);
            SEARCH_IO.execute(new Runnable() {
                @Override
                public void run() {
                    runFlight(flight, query);
                }
            });
        }
    }

    private static void runFlight(final InFlight flight, final String query) {
        flight.thread = Thread.currentThread();
        // 清理可能残留的中断标记（上一任务被 cancel 时产生）
        Thread.interrupted();
        TmdbSearchResult result = null;
        PinException error = null;
        try {
            if (!flight.cancelled) {
                result = fetchBlocking(query, flight);
            }
        } catch (PinException pe) {
            error = pe;
        } catch (Throwable th) {
            error = new PinException("搜索失败，请稍后重试", false, 0);
        }
        flight.thread = null;
        final List<Callback> callbacks;
        synchronized (INFLIGHT_LOCK) {
            if (INFLIGHT.get(flight.memKey) == flight) {
                INFLIGHT.remove(flight.memKey);
            }
            callbacks = new ArrayList<Callback>(flight.callbacks);
        }
        if (flight.cancelled) return;
        if (result != null && error == null) {
            memPut(flight.memKey, result);
        }
        for (Callback cb : callbacks) {
            post(cb, result, error);
        }
    }

    /**
     * 取消指定 query 的在途请求（Activity 销毁/新搜索替换旧查询时调用）：标记取消并中断工作线程，
     * 回调不再投递；已排队但未开始的任务会在 {@link #runFlight} 入口直接跳过（不堆积网络请求）。
     */
    public static void cancel(String rawQuery) {
        String query = PinText.safe(rawQuery);
        if (query.isEmpty()) return;
        String memKey = PinText.norm(query) + "|multi|1";
        InFlight flight;
        synchronized (INFLIGHT_LOCK) {
            flight = INFLIGHT.remove(memKey);
            if (flight == null) return;
            flight.cancelled = true;
            flight.callbacks.clear();
        }
        Thread t = flight.thread;
        if (t != null && t != Thread.currentThread()) {
            try {
                t.interrupt();
            } catch (Throwable ignored) {
            }
        }
    }

    private static TmdbSearchResult fetchBlocking(String query, InFlight flight) throws PinException {
        // v3.1.18：带季查询两阶段搜索
        // 阶段1：原词直搜 + 严格季号过滤（季号一致 + 基名一致）；videos 非空或无季查询 → 直接返回。
        boolean seasonQuery = SeasonTitle.queryHasSeason(query);
        JSONObject json = TmdbClient.searchMulti(query, 1);
        TmdbSearchResult result = TmdbSearchParser.parseMulti(json, query);
        if (seasonQuery) {
            result = TmdbSearchParser.filterVideosBySeason(result, query, false);
        }
        boolean stage1HasVideo = result != null && result.videos != null && !result.videos.isEmpty();
        if (!seasonQuery || stage1HasVideo) {
            return fillPersonsIfEmpty(result, query);
        }

        // 阶段2（仅带季且阶段1 videos 为空）：用基名再搜一次，允许无季条目但只保留 tv（裁决①）
        List<String> variants = SeasonTitle.variants(query, 2);
        String base = variants.size() > 1 ? variants.get(1) : null;
        if (TextUtils.isEmpty(base) || base.equals(query)) {
            return fillPersonsIfEmpty(result, query);
        }
        if (flight != null && flight.cancelled) return result;
        TmdbSearchResult baseResult = null;
        try {
            JSONObject baseJson = TmdbClient.searchMulti(base, 1);
            baseResult = TmdbSearchParser.parseMulti(baseJson, base);
            baseResult = TmdbSearchParser.filterVideosBySeason(baseResult, query, true);
        } catch (PinException pe) {
            if (flight != null && flight.cancelled) {
                return null;
            }
            // 阶段2异常（非取消）：降级返回阶段1结果
            baseResult = null;
        } catch (Throwable th) {
            baseResult = null;
        }
        if (baseResult == null) {
            // 阶段2失败：降级返回阶段1结果（可能为空的 videos + 影人）
            return fillPersonsIfEmpty(result, query);
        }
        TmdbSearchResult merged = new TmdbSearchResult();
        merged.query = result == null ? query : result.query;
        merged.persons = (result != null && result.persons != null && !result.persons.isEmpty())
                ? result.persons
                : (baseResult.persons == null ? new ArrayList<TmdbPerson.Item>() : baseResult.persons);
        if (baseResult.videos != null) {
            for (TmdbVideoItem v : baseResult.videos) {
                if (v == null) continue;
                merged.videos.add(v);
                if (v.isTv()) merged.tvs.add(v);
                else merged.movies.add(v);
            }
        }
        // v3.1.18-FIX：只有基名回退真的带回影视结果时才标记（仅影人非空不算）
        merged.usedBaseFallback = merged.videos != null && !merged.videos.isEmpty();
        return fillPersonsIfEmpty(merged, query);
    }

    /**
     * multi 偶发漏人：结果三类全空时补一次 {@code /search/person}（同样做过滤/去重/排序），失败静默忽略；
     * 补查结果为空时不写长期缓存（G7 短 TTL 30s）。
     */
    private static TmdbSearchResult fillPersonsIfEmpty(TmdbSearchResult result, String query) {
        if (result == null) return null;
        if (!result.isEmpty() || !FALLBACK_PERSON_WHEN_EMPTY) return result;
        try {
            List<TmdbPerson.Item> extra = TmdbPersonClient.searchPerson(query, 1);
            if (extra != null && !extra.isEmpty()) {
                List<TmdbPerson.Item> filtered = TmdbSearchParser.filterAndSortPersons(query, extra);
                if (!filtered.isEmpty()) result.persons = filtered;
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /**
     * 把请求异常转成可展示给用户的文案（不输出 token/URL，不透出英文原始错误，G2）。
     */
    public static String friendlyMessage(PinException e) {
        if (!TmdbClient.available()) return "未配置 TMDB 凭据，请在设置中填写";
        if (e == null) return "搜索失败，请稍后重试";
        int code = e.httpCode;
        if (code == 429) return "搜索过于频繁，请稍后重试";
        if (code >= 500) return "TMDB 服务异常，请稍后重试";
        if (code == 401 || code == 403) return "TMDB 凭据无效，请检查设置";
        if (code >= 400) return "搜索请求失败（HTTP " + code + "），请检查输入后重试";
        if (e.retryable) return "网络异常，请检查网络后重试";
        return "搜索失败，请稍后重试";
    }

    private static void post(final Callback callback, final TmdbSearchResult result,
                             final PinException error) {
        if (callback == null) return;
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                callback.onResult(result, error);
            }
        });
    }

    private static synchronized TmdbSearchResult memGet(String key) {
        CacheEntry e = MEM_LRU.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() > e.expireAt) {
            MEM_LRU.remove(key);
            return null;
        }
        return e.value;
    }

    private static synchronized void memPut(String key, TmdbSearchResult value) {
        if (MEM_LRU.size() >= MEM_MAX) {
            Map.Entry<String, CacheEntry> oldest = MEM_LRU.entrySet().iterator().next();
            if (oldest != null) MEM_LRU.remove(oldest.getKey());
        }
        long ttl = (value != null && value.isEmpty()) ? EMPTY_TTL_MS : MEM_TTL_MS;
        MEM_LRU.put(key, new CacheEntry(value, System.currentTimeMillis() + ttl));
    }
}
