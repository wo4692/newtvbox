package com.github.tvbox.osc.pin.health;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * v3.1.32 片源健康结果进程内缓存（LRU 256 + 按状态分档 TTL）。
 *
 * <p><b>纯内存</b>：进程退出即失效，不做任何磁盘/数据库/SharedPreferences 持久化，
 * 满足「health 结果只存内存、不把任何 URL 持久化到本地库」的合规口径。</p>
 *
 * <p>TTL：OK 300s / UNKNOWN 300s / FAILED 30s（失败只做短缓存，避免一次抖动长期挡住片源）；
 * 重测入口会忽略 TTL 强制重算（由调用方决定是否先查 {@link #get(String)}）。</p>
 */
public final class SourceHealthStore {

    private static final int MAX = 256;
    private static final long TTL_OK_MS = 300_000L;
    private static final long TTL_UNKNOWN_MS = 300_000L;
    private static final long TTL_FAILED_MS = 30_000L;

    private static final LinkedHashMap<String, SourceHealth> CACHE =
            new LinkedHashMap<String, SourceHealth>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, SourceHealth> eldest) {
                    return size() > MAX;
                }
            };

    private SourceHealthStore() {
    }

    static long ttlOf(int state) {
        switch (state) {
            case SourceHealth.OK:
                return TTL_OK_MS;
            case SourceHealth.UNKNOWN:
                return TTL_UNKNOWN_MS;
            case SourceHealth.FAILED:
                return TTL_FAILED_MS;
            default:
                return 0L;
        }
    }

    /** 命中且未过期返回副本；过期/未命中返回 null。 */
    public static synchronized SourceHealth get(String key) {
        if (key == null || key.isEmpty()) return null;
        SourceHealth h = CACHE.get(key);
        if (h == null) return null;
        long ttl = ttlOf(h.state);
        long now = System.currentTimeMillis();
        if (ttl <= 0L || h.testedAt <= 0L || now - h.testedAt > ttl) {
            CACHE.remove(key);
            return null;
        }
        return h.copy();
    }

    /** 只缓存已定结果（OK/FAILED/UNKNOWN），PENDING/TESTING 绝不入缓存。 */
    public static synchronized void put(String key, SourceHealth health) {
        if (key == null || key.isEmpty() || health == null || !health.isSettled()) return;
        SourceHealth copy = health.copy();
        if (copy.testedAt <= 0L) copy.testedAt = System.currentTimeMillis();
        CACHE.put(key, copy);
        prune();
    }

    public static synchronized void clear() {
        CACHE.clear();
    }

    private static void prune() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, SourceHealth>> it = CACHE.entrySet().iterator();
        while (it.hasNext()) {
            SourceHealth h = it.next().getValue();
            long ttl = h == null ? 0L : ttlOf(h.state);
            if (h == null || ttl <= 0L || now - h.testedAt > ttl) it.remove();
        }
    }
}
