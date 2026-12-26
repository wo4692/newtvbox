package com.github.tvbox.osc.pin.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 数字题材 ID → 中文名 的运行时字典（由 {@code PinRepository} 在拉取 /v1/works/options 后写入）。
 * 仅用于列表卡片在 {@code genres} 缺失时用 {@code genre_ids} 兜底显示，不发起额外请求。
 */
public final class PinGenreDictionary {

    private static final Map<String, Map<Integer, String>> MAP = new HashMap<>();

    private PinGenreDictionary() {
    }

    public static void put(String channel, List<PinGenreOption> options) {
        if (channel == null || options == null) return;
        Map<Integer, String> map = new HashMap<>();
        for (PinGenreOption o : options) {
            if (o == null) continue;
            int id = (int) o.numericId();
            if (id > 0) map.put(id, o.display());
        }
        synchronized (MAP) {
            MAP.put(channel.toLowerCase(Locale.ROOT), map);
        }
    }

    public static void putAll(String channel, List<PinGenreOption> options) {
        put(channel, options);
    }

    public static List<String> mapNames(String workType, int[] ids) {
        List<String> out = new ArrayList<>();
        if (ids == null || ids.length == 0) return out;
        String ch = workType == null ? "" : workType.toLowerCase(Locale.ROOT);
        Map<Integer, String> map;
        synchronized (MAP) {
            map = MAP.get(ch);
        }
        if (map == null || map.isEmpty()) return out;
        for (int id : ids) {
            String name = map.get(id);
            if (name != null && !name.isEmpty() && !out.contains(name)) out.add(name);
        }
        return out;
    }
}
