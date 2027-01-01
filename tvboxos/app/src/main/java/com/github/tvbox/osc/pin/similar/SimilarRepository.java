package com.github.tvbox.osc.pin.similar;

import android.util.Log;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinException;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 相似影片仓库（v3.1.36）：纯内存 LRU + TTL，绝不落盘、绝不写负缓存。
 *
 * <p>缓存上限 32 条、TTL 10 分钟、key={@code sim|id|lang}；
 * 仅 {@code ready=true} 且非空列表写入。404 / {@code ready:false} / 异常 / 取消
 * 一律回调空列表 + {@code ready=false}，不缓存、不弹 Toast、不占高。</p>
 *
 * <p>{@link #cancel()} 递增代际号，作废所有在途回调；{@code deliver} 同时以弱引用持
 * Callback，避免主线程 Message 在页面销毁后仍强持有 Callback → Activity。</p>
 */
public final class SimilarRepository {

    private static final String TAG = "SimilarRepo";
    private static final int MAX_ENTRIES = 32;
    private static final long TTL_MS = 10L * 60L * 1000L;

    /** 取消代际号：每次 cancel() +1，在途请求与主线程投递均校验代际。 */
    private static final AtomicLong GENERATION = new AtomicLong(0L);

    private static final LinkedHashMap<String, Entry> CACHE =
            new LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true);

    private SimilarRepository() {
    }

    public interface Callback {
        void onResult(List<SimilarCard> cards, boolean ready);
    }

    private static final class Entry {
        final List<SimilarCard> cards;
        final long expiresAt;

        Entry(List<SimilarCard> cards, long expiresAt) {
            this.cards = cards;
            this.expiresAt = expiresAt;
        }

        boolean alive(long now) {
            return now < expiresAt;
        }
    }

    /** 异步加载；回调保证在主线程执行。 */
    public static void load(final long signedId, final String lang, final Callback cb) {
        if (cb == null) return;
        final long gen = GENERATION.get();
        final String lg = lang == null ? "" : lang.trim().toLowerCase(Locale.ROOT);
        if (signedId == 0L || signedId == Long.MIN_VALUE || !SimilarEndpoints.LANG.equals(lg)) {
            deliver(cb, Collections.<SimilarCard>emptyList(), false, gen);
            return;
        }
        final String key = cacheKey(signedId, lg);
        Entry hit = get(key);
        if (hit != null) {
            deliver(cb, hit.cards, true, gen);
            return;
        }

        try {
            PinConfig.IO.execute(new Runnable() {
                @Override
                public void run() {
                    if (Thread.currentThread().isInterrupted() || gen != GENERATION.get()) return;
                    try {
                        JSONObject obj = SimilarApiClient.getSimilar(
                                signedId, SimilarEndpoints.LIMIT, lg);
                        if (obj == null) {
                            // HTTP 404：单次即返，不缓存
                            deliver(cb, Collections.<SimilarCard>emptyList(), false, gen);
                            return;
                        }
                        SimilarResponse resp = SimilarResponse.fromJson(obj);
                        List<SimilarCard> cards = SimilarCardMapper.parseItems(
                                resp, SimilarEndpoints.LIMIT);
                        if (!resp.ready || cards.isEmpty()) {
                            // ready:false / 空列表：纯隐藏，不缓存
                            deliver(cb, Collections.<SimilarCard>emptyList(), false, gen);
                            return;
                        }
                        List<SimilarCard> immutable = Collections.unmodifiableList(
                                new ArrayList<SimilarCard>(cards));
                        put(key, new Entry(immutable, System.currentTimeMillis() + TTL_MS));
                        deliver(cb, immutable, true, gen);
                    } catch (PinException pe) {
                        Log.i(TAG, "load failed: " + pe.getMessage());
                        deliver(cb, Collections.<SimilarCard>emptyList(), false, gen);
                    } catch (Throwable th) {
                        Log.i(TAG, "load error: " + th.getMessage());
                        deliver(cb, Collections.<SimilarCard>emptyList(), false, gen);
                    }
                }
            });
        } catch (Throwable th) {
            Log.i(TAG, "submit failed: " + th.getMessage());
            deliver(cb, Collections.<SimilarCard>emptyList(), false, gen);
        }
    }

    /** 作废在途加载与主线程投递（页面销毁 / 身份切换时调用）。 */
    public static void cancel() {
        GENERATION.incrementAndGet();
    }

    private static String cacheKey(long signedId, String lang) {
        return "sim|" + signedId + "|" + lang;
    }

    private static synchronized Entry get(String key) {
        Entry e = CACHE.get(key);
        if (e == null) return null;
        if (!e.alive(System.currentTimeMillis())) {
            CACHE.remove(key);
            return null;
        }
        return e;
    }

    /** 仅成功（ready=true 且非空）才写入；超容量淘汰最久未访问项。 */
    private static synchronized void put(String key, Entry entry) {
        if (entry == null || entry.cards == null || entry.cards.isEmpty()) return;
        CACHE.put(key, entry);
        while (CACHE.size() > MAX_ENTRIES) {
            String oldest = null;
            for (Map.Entry<String, Entry> e : CACHE.entrySet()) {
                oldest = e.getKey();
                break;
            }
            if (oldest == null) break;
            CACHE.remove(oldest);
        }
    }

    /** 仅供调试/测试清空内存缓存。 */
    public static synchronized void clear() {
        CACHE.clear();
    }

    private static void deliver(final Callback cb, final List<SimilarCard> cards,
                                final boolean ready, final long gen) {
        if (cb == null || gen != GENERATION.get()) return;
        final WeakReference<Callback> ref = new WeakReference<Callback>(cb);
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (gen != GENERATION.get()) return;
                Callback target = ref.get();
                if (target != null) target.onResult(cards, ready);
            }
        });
    }
}
