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
 * <p>TTL（v3.1.42）：OK 300s / 确凿死链 FAILED 5s；<b>UNVERIFIED（未验证/超时/403/5xx/DNS/
 * SSL/IO/msg）一律不缓存</b>，避免一次误判持续污染；重测入口忽略 TTL 强制重算。</p>
 */
public final class SourceHealthStore {

    private static final int MAX = 256;
    private static final long TTL_OK_MS = 300_000L;
    private static final long TTL_FAILED_MS = 5_000L;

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

    /** 只缓存 OK / 确凿死链 FAILED；PENDING/TESTING/UNVERIFIED 一律不入缓存。 */
    public static synchronized void put(String key, SourceHealth health) {
        if (key == null || key.isEmpty() || health == null || !health.isCacheable()) return;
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
