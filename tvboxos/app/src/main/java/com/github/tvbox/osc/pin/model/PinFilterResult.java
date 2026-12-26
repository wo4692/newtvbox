package com.github.tvbox.osc.pin.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code POST /v1/filter/query} 返回：{@code total / has_more / items}（剧集频道额外有
 * {@code relaxed / channel}）。线上未返回 {@code next_offset}，缺省时按 {@code offset + items.size()} 计算。
 */
public final class PinFilterResult {

    public int total;
    public boolean hasMore;
    public int nextOffset;
    public String relaxed = "";
    public String channel = "";
    public List<PinWork> items = new ArrayList<>();

    public static PinFilterResult fromJson(JSONObject obj, int offset, int limit) {
        PinFilterResult result = new PinFilterResult();
        if (obj == null) return result;
        result.total = obj.optInt("total", 0);
        result.hasMore = obj.optBoolean("has_more", false);
        result.relaxed = obj.optString("relaxed", "");
        result.channel = obj.optString("channel", "");
        JSONArray items = obj.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                PinWork w = PinWork.fromJson(items.optJSONObject(i));
                if (w != null && w.id != 0) result.items.add(w);
            }
        }
        int next = obj.optInt("next_offset", -1);
        if (next < 0) next = offset + (result.items.isEmpty() ? limit : result.items.size());
        result.nextOffset = next;
        return result;
    }
}
