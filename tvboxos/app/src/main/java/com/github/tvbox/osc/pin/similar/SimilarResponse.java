package com.github.tvbox.osc.pin.similar;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * {@code GET /v1/similar} 响应体：顶层 {@code ready} + {@code items}（hot_card 数组）。
 *
 * <p>字段按架构定稿：列表取 {@code items}、顶层 {@code ready}、请求 {@code lang=zh}。
 * 响应可能带 {@code ready:false}（表未就绪），此时端上一律纯隐藏、不写缓存。</p>
 */
public final class SimilarResponse {

    public final boolean ready;
    public final List<JSONObject> items;

    public SimilarResponse(boolean ready, List<JSONObject> items) {
        this.ready = ready;
        this.items = items == null
                ? Collections.<JSONObject>emptyList()
                : Collections.unmodifiableList(new ArrayList<JSONObject>(items));
    }

    public static SimilarResponse fromJson(JSONObject obj) {
        if (obj == null) return new SimilarResponse(false, null);
        boolean ready = obj.optBoolean("ready", true);
        JSONArray arr = obj.optJSONArray("items");
        List<JSONObject> list = new ArrayList<JSONObject>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) list.add(o);
            }
        }
        return new SimilarResponse(ready, list);
    }
}
