package com.github.tvbox.osc.pin.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code GET /v1/search?q=&scope=all&lang=zh&limit=&offset=} 结果。
 *
 * <p>只取 {@code exact} + {@code title}，按 {@code id} 去重，{@code exact} 优先；
 * {@code people}（演员关联）与 {@code related}（不相关推荐）一律忽略。</p>
 */
public final class PinSearchResult {

    public String query = "";
    public List<PinWork> works = new ArrayList<>();
    public boolean hasMore;
    public int nextOffset;
    public int exactCount;
    public int titleCount;

    public static PinSearchResult fromJson(JSONObject obj, int offset, int limit) {
        PinSearchResult result = new PinSearchResult();
        if (obj == null) return result;
        result.query = obj.optString("query", "");
        Set<Long> seen = new HashSet<>();
        JSONArray exact = obj.optJSONArray("exact");
        JSONArray title = obj.optJSONArray("title");
        result.exactCount = merge(result.works, seen, exact);
        result.titleCount = merge(result.works, seen, title);
        result.hasMore = obj.optBoolean("has_more", false);
        int next = obj.optInt("next_offset", -1);
        if (next < 0) next = offset + (result.works.size() > 0 ? result.works.size() : limit);
        result.nextOffset = next;
        return result;
    }

    private static int merge(List<PinWork> out, Set<Long> seen, JSONArray array) {
        int added = 0;
        if (array == null) return 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            PinWork w = PinWork.fromJson(o);
            if (w == null) continue;
            if (w.id == 0) continue;
            if (!seen.add(w.id)) continue;
            out.add(w);
            added++;
        }
        return added;
    }
}
