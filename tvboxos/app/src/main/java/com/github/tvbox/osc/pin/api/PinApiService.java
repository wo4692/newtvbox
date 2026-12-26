package com.github.tvbox.osc.pin.api;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.model.PinFilterQuery;
import com.github.tvbox.osc.pin.model.PinFilterResult;
import com.github.tvbox.osc.pin.model.PinGenreOption;
import com.github.tvbox.osc.pin.model.PinSearchResult;
import com.github.tvbox.osc.pin.model.PinWorkDetail;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 片库接口装配（严格对齐《品味后端数据服务调用文档 v1.0》）：
 * <ul>
 *   <li>{@code GET /v1/search?q=&scope=all&lang=zh&limit=&offset=}</li>
 *   <li>{@code POST /v1/filter/query?lang=zh}（JSON body）</li>
 *   <li>{@code GET /v1/movies/{id}?lang=zh}（电影 id 为正，剧集/综艺/动画为负）</li>
 *   <li>{@code GET /v1/meta/filter-options}（电影题材：17 个中文名）</li>
 *   <li>{@code GET /v1/works/options?channel=series|variety|anime}（数字题材 ID 字典）</li>
 * </ul>
 */
public final class PinApiService {

    private PinApiService() {
    }

    public static PinSearchResult search(String q, int limit, int offset) throws PinException {
        Map<String, String> query = new HashMap<>();
        query.put("q", q == null ? "" : q);
        // 必须显式传 scope=all：不传会走旧 search() 分支返回全空数组
        query.put("scope", "all");
        query.put("lang", "zh");
        query.put("limit", String.valueOf(limit <= 0 ? 20 : Math.min(limit, 60)));
        query.put("offset", String.valueOf(Math.max(0, offset)));
        JSONObject obj = PinApiClient.get("/v1/search", query);
        return PinSearchResult.fromJson(obj, Math.max(0, offset), limit <= 0 ? 20 : limit);
    }

    public static PinFilterResult filter(PinFilterQuery query) throws PinException {
        PinFilterQuery q = query == null ? new PinFilterQuery() : query;
        Map<String, String> params = new HashMap<>();
        params.put("lang", "zh");
        JSONObject obj = PinApiClient.post("/v1/filter/query", params, q.toJson());
        return PinFilterResult.fromJson(obj, q.offset, q.limit);
    }

    public static PinWorkDetail detail(long id) throws PinException {
        Map<String, String> query = new HashMap<>();
        query.put("lang", "zh");
        JSONObject obj = PinApiClient.get("/v1/movies/" + id, query);
        return PinWorkDetail.fromDetailJson(obj);
    }

    /** 电影题材字典：/v1/meta/filter-options 的 genres（17 个中文字符串，顺序即后端返回顺序）。 */
    public static List<PinGenreOption> movieGenres() throws PinException {
        JSONObject obj = PinApiClient.get("/v1/meta/filter-options", null);
        return parseMovieGenres(obj);
    }

    /** 剧集 / 综艺 / 动画题材字典：/v1/works/options?channel=xxx 的 genres（{id,name} 数字 ID）。 */
    public static List<PinGenreOption> worksOptions(String channel) throws PinException {
        String ch = PinConfig.normalizeChannel(channel);
        if (PinConfig.CH_MOVIE.equals(ch)) {
            // 电影绝不能取 works 选项（返回 0 条）
            return movieGenres();
        }
        Map<String, String> query = new HashMap<>();
        query.put("channel", ch);
        JSONObject obj = PinApiClient.get("/v1/works/options", query);
        return parseWorksGenres(obj);
    }

    static List<PinGenreOption> parseMovieGenres(JSONObject obj) {
        List<PinGenreOption> list = new ArrayList<>();
        if (obj == null) return list;
        JSONArray genres = obj.optJSONArray("genres");
        if (genres == null) return list;
        for (int i = 0; i < genres.length(); i++) {
            Object raw = genres.opt(i);
            if (raw == null) continue;
            String name = String.valueOf(raw).trim();
            if (name.isEmpty() || "null".equals(name)) continue;
            if (raw instanceof JSONObject) {
                JSONObject o = (JSONObject) raw;
                String n = firstNonEmpty(o.optString("name", ""), o.optString("title", ""));
                if (!n.isEmpty()) list.add(new PinGenreOption(n, n, false));
                continue;
            }
            list.add(new PinGenreOption(name, name, false));
        }
        return list;
    }

    static List<PinGenreOption> parseWorksGenres(JSONObject obj) {
        List<PinGenreOption> list = new ArrayList<>();
        if (obj == null) return list;
        JSONArray genres = obj.optJSONArray("genres");
        if (genres == null) genres = obj.optJSONArray("options");
        if (genres == null) genres = obj.optJSONArray("items");
        if (genres == null) return list;
        for (int i = 0; i < genres.length(); i++) {
            JSONObject o = genres.optJSONObject(i);
            if (o == null) continue;
            long id = o.optLong("id", o.optLong("genre_id", o.optLong("value", 0L)));
            String name = firstNonEmpty(o.optString("name", ""), o.optString("title", o.optString("label", "")));
            if (id <= 0) continue;
            if (name.isEmpty()) name = String.valueOf(id);
            list.add(new PinGenreOption(String.valueOf(id), name, true));
        }
        return list;
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        return b == null ? "" : b.trim();
    }

    /** 后端 work_type 归一化工具（供 UI 侧复用）。 */
    public static String normalizeWorkType(String raw) {
        if (raw == null) return "";
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if ("tv".equals(t)) return PinConfig.CH_SERIES;
        return t;
    }
}
