package com.github.tvbox.osc.pin.content;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.local.FilterMaps;
import com.github.tvbox.osc.pin.model.PinWork;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 自有首页内容仓库：全部读自有内容库只读端点（复用 OkHttp3，不引入 Retrofit）。
 *
 * <ul>
 *   <li>{@link #probeHotGroups()} / {@link #probeChartKeys()}：无参探活解析 groups / charts；</li>
 *   <li>{@link #loadHomeRows}：四个 *_hot 分组按 rank 交错 + id 去重（禁用 /v1/home/grid）；</li>
 *   <li>{@link #loadGroup} / {@link #loadChart}：榜单首屏与具名榜惰性子 tab；</li>
 *   <li>{@link #loadHotSearch}：搜索页热搜词；</li>
 *   <li>{@link #loadFilter}：POST /v1/filter/query，严格禁传 uid/hide_states/exclude/token。</li>
 * </ul>
 */
public final class OwnHomeRepository {

    public interface Callback<T> {
        void onSuccess(T data);

        void onFailure(String msg);
    }

    public static final class FilterPage {
        public List<ChartCard> items = new ArrayList<>();
        public int total;
        public boolean hasMore;
    }

    /** 搜索页热门榜分组（电视榜 / 电影榜 / 综艺榜）。 */
    public static final class HotSearchGroup {
        public String title;
        public List<String> words = new ArrayList<>();

        public HotSearchGroup(String title) {
            this.title = title;
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String KEY_HOT_CATALOG = "hot:catalog";
    private static final String KEY_CHART_CATALOG = "charts:catalog";

    private OwnHomeRepository() {
    }

    // ---------------- 探活（无参动态发现） ----------------

    /** 无参探活 /v1/hot，返回 groups 名称 → 条数。 */
    public static Map<String, Integer> probeHotGroups() {
        try {
            JSONObject obj = fetchJson(KEY_HOT_CATALOG, "/v1/hot", null, null);
            return parseCounts(obj.optJSONObject("groups"));
        } catch (Throwable ignored) {
            return Collections.emptyMap();
        }
    }

    /** 无参探活 /v1/charts，返回 charts 名称 → 条数。 */
    public static Map<String, Integer> probeChartKeys() {
        try {
            JSONObject obj = fetchJson(KEY_CHART_CATALOG, "/v1/charts", null, null);
            return parseCounts(obj.optJSONObject("charts"));
        } catch (Throwable ignored) {
            return Collections.emptyMap();
        }
    }

    /** 带标题的榜单目录。 */
    public static Map<String, String> chartTitles() {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            JSONObject obj = fetchJson(KEY_CHART_CATALOG, "/v1/charts", null, null);
            JSONObject charts = obj.optJSONObject("charts");
            if (charts == null) return out;
            for (String key : jsonKeys(charts)) {
                JSONObject entry = charts.optJSONObject(key);
                out.put(key, entry == null ? key : entry.optString("title", key));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    // ---------------- 异步 API ----------------

    /** 探活并按分组加载全部热播组（供诊断 / 通用浏览）。 */
    public static void loadGroups(final Callback<List<OwnHomeGroup>> cb) {
        execute(new Task<List<OwnHomeGroup>>() {
            @Override
            public List<OwnHomeGroup> run() throws PinException {
                JSONObject catalog = fetchJson(KEY_HOT_CATALOG, "/v1/hot", null, null);
                JSONObject groups = catalog.optJSONObject("groups");
                List<OwnHomeGroup> out = new ArrayList<>();
                if (groups == null) return out;
                for (String key : jsonKeys(groups)) {
                    if (ChartKeyClassifier.isBrowseOnly(key)) continue;
                    List<ChartCard> cards = loadGroupSync(key);
                    OwnHomeGroup g = new OwnHomeGroup(key, titleOf(key));
                    g.total = groups.optInt(key, cards.size());
                    g.cards = cards;
                    out.add(g);
                }
                return out;
            }
        }, cb);
    }

    /** 主页 5 列海报数据：movie_hot / series_hot / variety_hot / anime_hot 按 rank 交错 + id 去重。 */
    public static void loadHomeRows(Callback<List<ChartCard>> cb) {
        execute(new Task<List<ChartCard>>() {
            @Override
            public List<ChartCard> run() throws PinException {
                List<List<ChartCard>> buckets = new ArrayList<>();
                for (String key : ChartKeyClassifier.HOME_INTERLEAVE_KEYS) {
                    buckets.add(loadGroupSync(key));
                }
                return interleave(buckets);
            }
        }, cb);
    }

    /** 加载单个 /v1/hot?group= 分组（热播、*_rank 榜首屏通用）。 */
    public static void loadGroup(final String group, final Callback<List<ChartCard>> cb) {
        execute(new Task<List<ChartCard>>() {
            @Override
            public List<ChartCard> run() throws PinException {
                return loadGroupSync(group);
            }
        }, cb);
    }

    /** 按需惰性加载具名榜 /v1/charts?key=。 */
    public static void loadChart(final String key, final Callback<List<ChartCard>> cb) {
        execute(new Task<List<ChartCard>>() {
            @Override
            public List<ChartCard> run() throws PinException {
                return loadChartSync(key);
            }
        }, cb);
    }

    /** 搜索页热搜词（keyword == title_orig，副标题仅 title_orig != title 时显示）。 */
    public static void loadHotSearch(Callback<List<PinWork>> cb) {
        execute(new Task<List<PinWork>>() {
            @Override
            public List<PinWork> run() throws PinException {
                Map<String, String> q = new HashMap<>();
                q.put("lang", "zh");
                q.put("region", "cn");
                q.put("limit", "10");
                JSONObject obj = fetchJson("hotsearch:zh:cn:10", "/v1/hot/search", q, null);
                if (!obj.optBoolean("ready", true)) {
                    return Collections.emptyList();
                }
                JSONObject groups = obj.optJSONObject("groups");
                List<PinWork> out = new ArrayList<>();
                if (groups == null) return out;
                Set<String> seen = new HashSet<>();
                String[] channels = {"movie", "series", "variety", "anime"};
                for (String ch : channels) {
                    JSONObject group = groups.optJSONObject(ch);
                    if (group == null) continue;
                    JSONArray items = group.optJSONArray("items");
                    if (items == null) continue;
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject o = items.optJSONObject(i);
                        if (o == null) continue;
                        String keyword = o.optString("keyword", "").trim();
                        if (keyword.isEmpty() || seen.contains(keyword)) continue;
                        seen.add(keyword);
                        PinWork w = ContentCardMapper.toPinWork(o);
                        if (w == null) continue;
                        w.title = keyword;
                        w.titleOrig = o.optString("title_orig", "").trim();
                        w.voteAvg = o.optDouble("score", w.voteAvg);
                        w.score = w.voteAvg;
                        w.scoreLabel = PinConfig.scoreSourceLabel(w.workType);
                        out.add(w);
                    }
                }
                return out;
            }
        }, cb);
    }

    /**
     * 搜索页右列热门榜分组：复用 {@code hotsearch:zh:cn:10} 缓存与 /v1/hot/search 请求，
     * 直接解析原始 {@code groups} 键（series→电视榜、movie→电影榜、variety→综艺榜，
     * anime 并入电影榜尾部）；组内按 keyword 去重、每组最多 8 个词。
     */
    public static void loadHotSearchGroups(final Callback<List<HotSearchGroup>> cb) {
        execute(new Task<List<HotSearchGroup>>() {
            @Override
            public List<HotSearchGroup> run() throws PinException {
                Map<String, String> q = new HashMap<>();
                q.put("lang", "zh");
                q.put("region", "cn");
                q.put("limit", "10");
                JSONObject obj = fetchJson("hotsearch:zh:cn:10", "/v1/hot/search", q, null);
                if (!obj.optBoolean("ready", true)) return Collections.emptyList();
                JSONObject groups = obj.optJSONObject("groups");
                if (groups == null) return Collections.emptyList();
                HotSearchGroup tv = new HotSearchGroup("电视榜");
                HotSearchGroup movie = new HotSearchGroup("电影榜");
                HotSearchGroup variety = new HotSearchGroup("综艺榜");
                appendGroupWords(tv, groupItems(groups, "series"));
                appendGroupWords(movie, groupItems(groups, "movie"));
                appendGroupWords(variety, groupItems(groups, "variety"));
                appendGroupWords(movie, groupItems(groups, "anime"));
                List<HotSearchGroup> out = new ArrayList<>();
                if (!tv.words.isEmpty()) out.add(tv);
                if (!movie.words.isEmpty()) out.add(movie);
                if (!variety.words.isEmpty()) out.add(variety);
                return out;
            }
        }, cb);
    }

    /** /v1/hot/search 的 groups.<ch> 是 {"total":n,"items":[...]} 对象，取其中 items 数组。 */
    private static JSONArray groupItems(JSONObject groups, String key) {
        JSONObject group = groups == null ? null : groups.optJSONObject(key);
        return group == null ? null : group.optJSONArray("items");
    }

    private static void appendGroupWords(HotSearchGroup group, JSONArray items) {
        if (items == null) return;
        for (int i = 0; i < items.length() && group.words.size() < 8; i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String keyword = o.optString("keyword", "").trim();
            if (keyword.isEmpty() || group.words.contains(keyword)) continue;
            group.words.add(keyword);
        }
    }

    /** POST /v1/filter/query（严格禁传用户侧字段；页码从 1 开始）。 */
    public static void loadFilter(final String channel, final JSONObject body,
                                  final int page, final Callback<FilterPage> cb) {
        loadFilter(channel, body, page, false, cb);
    }

    /**
     * POST /v1/filter/query；{@code ouameiGuard=true} 时按 19 国精确白名单二次校验
     * {@code domain_name}，剔除后端 {@code eu} 粗口径误收的日本 / 韩国等非欧美条目。
     */
    public static void loadFilter(final String channel, final JSONObject body,
                                  final int page, final boolean ouameiGuard,
                                  final Callback<FilterPage> cb) {
        execute(new Task<FilterPage>() {
            @Override
            public FilterPage run() throws PinException {
                JSONObject req = body == null ? new JSONObject() : body;
                int limit = req.optInt("limit", PinConfig.PAGE_LIMIT);
                int offset = Math.max(0, (page - 1) * limit);
                try {
                    req.put("offset", offset);
                    req.put("limit", limit);
                    if (!TextUtils.isEmpty(channel)) req.put("channel", channel);
                } catch (Throwable ignored) {
                }
                // 审查 #7：仅缓存前 3 页筛选组合，深翻页不落盘；磁盘侧另有 64 文件 / 16MB LRU 上限
                String key = page <= 3 ? "filter:" + channel + ":" + req.toString() : null;
                JSONObject obj = fetchJson(key, "/v1/filter/query", null, req);
                FilterPage fp = new FilterPage();
                fp.total = obj.optInt("total", 0);
                fp.hasMore = obj.optBoolean("has_more", false);
                JSONArray items = obj.optJSONArray("items");
                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject o = items.optJSONObject(i);
                        ChartCard c = ContentCardMapper.parseChartCard(o);
                        if (c == null || !c.isTmdb()) continue;
                        if (ouameiGuard && !ouameiAllowed(c.tmdbCard.domainName)) continue;
                        fp.items.add(c);
                    }
                }
                return fp;
            }
        }, cb);
    }

    /** 「欧美」精确守卫：domain_name 非空时须命中 19 国白名单；未知/空值保守保留（不误杀）。 */
    private static boolean ouameiAllowed(String domain) {
        if (TextUtils.isEmpty(domain)) return true;
        FilterMaps.CountrySel sel = FilterMaps.country(domain);
        if (sel.impossible || sel.excludeCn || sel.other) return false;
        return (sel.mask & FilterMaps.MASK_OUAMEI) != 0;
    }

    // ---------------- 同步内核 ----------------

    private static List<ChartCard> loadGroupSync(String group) throws PinException {
        if (TextUtils.isEmpty(group)) return Collections.emptyList();
        Map<String, String> q = new HashMap<>();
        q.put("group", group);
        JSONObject obj = fetchJson("hot:" + group, "/v1/hot", q, null);
        return parseItems(obj.optJSONArray("items"), expectedWorkType(group));
    }

    private static List<ChartCard> loadChartSync(String key) throws PinException {
        if (TextUtils.isEmpty(key)) return Collections.emptyList();
        Map<String, String> q = new HashMap<>();
        q.put("key", key);
        JSONObject obj = fetchJson("charts:" + key, "/v1/charts", q, null);
        return parseItems(obj.optJSONArray("items"), expectedWorkType(key));
    }

    /** 热播 / 榜单分组频道归属：禁止后端把剧集等错放进别的频道（如「扯淡电影史」进热播综艺）。 */
    private static String expectedWorkType(String groupOrKey) {
        if (TextUtils.isEmpty(groupOrKey)) return "";
        String g = groupOrKey.toLowerCase(Locale.ROOT);
        if (g.contains("variety")) return PinConfig.CH_VARIETY;
        if (g.contains("series")) return PinConfig.CH_SERIES;
        if (g.contains("anime")) return PinConfig.CH_ANIME;
        if (g.contains("movie")) return PinConfig.CH_MOVIE;
        return "";
    }

    private static List<ChartCard> parseItems(JSONArray array, String expectedWorkType) {
        List<ChartCard> out = new ArrayList<>();
        if (array == null) return out;
        for (int i = 0; i < array.length(); i++) {
            ChartCard c = ContentCardMapper.parseChartCard(array.optJSONObject(i));
            if (c == null || TextUtils.isEmpty(c.displayTitle)) continue;
            if (!TextUtils.isEmpty(expectedWorkType) && c.isTmdb()
                    && !expectedWorkType.equals(c.tmdbCard.workType)) continue;
            out.add(c);
        }
        return out;
    }

    /** 四组按 rank 升序指针交错，按 abs(id)+work_type 去重。 */
    static List<ChartCard> interleave(List<List<ChartCard>> buckets) {
        for (List<ChartCard> b : buckets) {
            Collections.sort(b, new Comparator<ChartCard>() {
                @Override
                public int compare(ChartCard a, ChartCard b) {
                    int ra = a == null ? Integer.MAX_VALUE : a.rank;
                    int rb = b == null ? Integer.MAX_VALUE : b.rank;
                    return ra - rb;
                }
            });
        }
        List<ChartCard> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int[] idx = new int[buckets.size()];
        boolean progressed = true;
        while (progressed) {
            progressed = false;
            for (int g = 0; g < buckets.size(); g++) {
                List<ChartCard> b = buckets.get(g);
                while (idx[g] < b.size()) {
                    ChartCard c = b.get(idx[g]++);
                    String key = identityOf(c);
                    if (key == null || !seen.add(key)) continue;
                    out.add(c);
                    progressed = true;
                    break;
                }
            }
        }
        return out;
    }

    private static String identityOf(ChartCard c) {
        if (c == null) return null;
        if (c.tmdbCard != null && c.tmdbCard.tmdbId > 0) {
            return Math.abs(c.tmdbCard.tmdbId) + ":" + c.tmdbCard.workType;
        }
        return "ext:" + (c.externalCard == null ? c.displayTitle : c.externalCard.id);
    }

    /** 统一取数：30min TTL 缓存 → 网络 → ready:false/失败回落快照。 */
    private static JSONObject fetchJson(String cacheKey, String path,
                                        Map<String, String> query, JSONObject body) throws PinException {
        JSONObject cached = ContentCache.get(cacheKey);
        if (cached != null) return cached;
        try {
            JSONObject obj = body == null
                    ? ContentLibraryClient.get(path, query)
                    : ContentLibraryClient.post(path, body);
            if (obj != null && !obj.optBoolean("ready", true)) {
                JSONObject snapshot = ContentCache.snapshot(cacheKey);
                if (snapshot != null) return snapshot;
                throw new PinException("内容库暂不可用", true, 0);
            }
            if (obj != null) ContentCache.put(cacheKey, obj);
            return obj;
        } catch (PinException pe) {
            JSONObject snapshot = ContentCache.snapshot(cacheKey);
            if (snapshot != null) return snapshot;
            throw pe;
        }
    }

    private static Map<String, Integer> parseCounts(JSONObject obj) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (obj == null) return out;
        for (String k : jsonKeys(obj)) {
            out.put(k, obj.optInt(k, 0));
        }
        return out;
    }

    /** Android org.json.JSONObject 仅提供 keys() 迭代器，统一转成 key 列表。 */
    private static List<String> jsonKeys(JSONObject obj) {
        List<String> out = new ArrayList<>();
        if (obj == null) return out;
        Iterator<String> it = obj.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (!TextUtils.isEmpty(k)) out.add(k);
        }
        return out;
    }

    private static String titleOf(String key) {
        Map<String, String> titles = chartTitles();
        String t = titles.get(key);
        if (!TextUtils.isEmpty(t)) return t;
        if (key.endsWith("_hot")) return "热播";
        if (key.endsWith("_rank")) return "榜单";
        return key;
    }

    // ---------------- 线程切换 ----------------

    private interface Task<T> {
        T run() throws PinException;
    }

    private static <T> void execute(final Task<T> task, final Callback<T> cb) {
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final T result = task.run();
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onSuccess(result);
                        }
                    });
                } catch (final Throwable th) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) {
                                cb.onFailure(th instanceof PinException ? th.getMessage() : "内容库加载失败");
                            }
                        }
                    });
                }
            }
        });
    }
}
