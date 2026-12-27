package com.github.tvbox.osc.pin.douban;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.util.LOG;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * v3.1.5：豆瓣导航源的原生实现。
 *
 * <p>配置里的 {@code drpy_js_豆瓣}（api 为 {@code ./js/豆瓣.js}）原本通过 QuickJS 执行
 * 一套 ES module 脚本（dual.js / catvod.js / net.js + {@code _http} 同步回调）来请求
 * 豆瓣接口。真机上该脚本链路在部分环境里取不到数据，导致「热播剧集 / 热播综艺 /
 * 热门电影 / 热门动漫 / 电影榜单 / 电视剧榜单 / 我的豆瓣」全部显示「没找到数据」。
 * 这里用 Java + OkHttp 直接复刻 {@code js/豆瓣.js} 的全部接口与字段映射：</p>
 *
 * <ul>
 *   <li>{@link #homeJson()}：等价 {@code homeContent()}，返回 {@code class / filters / list}；</li>
 *   <li>{@link #categoryJson(String, int, Map)}：等价 {@code categoryContent()}，返回
 *       与脚本一致的分页 JSON（{@code page/pagecount/limit/total/list}）；</li>
 *   <li>条目仍为 {@code vod_id = "msearch:" + 片名} 的纯导航卡片，点击后由客户端去其它
 *       可搜索站点找可播放源（与脚本行为完全一致）。</li>
 * </ul>
 *
 * <p>网络使用独立的 OkHttpClient（不走 {@code OkGoHelper} 的 DoH/代理配置），与 TMDB
 * 客户端同一策略，避免默认客户端差异导致取不到数据。失败时调用方会回退原 JS 爬虫。</p>
 */
public final class DoubanSource {

    private static final String API = "https://frodo.douban.com/rexxar/api/v2";
    private static final String KEY = "apikey=0ac44ae016490db2204ce0a042db2916";
    private static final String USER_ID = "2297669";
    private static final int LIMIT = 30;
    /** 连接/读写超时尽量收紧：最多 2 次尝试（仅 IOException / 5xx 重试），总耗时不超过 12s。 */
    private static final int CONNECT_TIMEOUT_S = 2;
    private static final int IO_TIMEOUT_S = 4;

    /** 与 js/豆瓣.js 完全一致的微信小程序 UA 与 Referer（豆瓣接口要求）。 */
    private static final String UA = "Mozilla/5.0 (Windows NT 6.1; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/53.0.2785.143 Safari/537.36 MicroMessenger/7.0.9.501 NetType/WIFI MiniProgramEnv/Windows WindowsWechat";
    private static final String REFERER = "https://servicewechat.com/wx2f9b06c1de1ccfca/84/page-frame.html";
    /** 豆瓣图片有防盗链，客户端支持在图片 URL 后追加 {@code @Referer=}。 */
    private static final String PIC_REFERER = "@Referer=https://movie.douban.com/";

    private static final String[] YEARS = {
            "2026", "2025", "2024", "2023", "2022", "2021", "2020", "2019",
            "2010年代", "2000年代", "90年代", "80年代", "70年代", "60年代", "更早"
    };
    private static final String[] MOVIE_AREAS = {
            "华语", "欧美", "韩国", "日本", "中国大陆", "美国", "中国香港", "中国台湾", "英国",
            "法国", "德国", "意大利", "西班牙", "印度", "泰国", "俄罗斯", "加拿大", "澳大利亚",
            "爱尔兰", "瑞典", "巴西", "丹麦"
    };
    private static final String[] TV_AREAS = {
            "华语", "欧美", "国外", "韩国", "日本", "中国大陆", "中国香港", "美国", "英国", "泰国",
            "中国台湾", "意大利", "法国", "德国", "西班牙", "俄罗斯", "瑞典", "巴西", "丹麦",
            "印度", "加拿大", "爱尔兰", "澳大利亚"
    };
    private static final String[] MOVIE_TYPES = {
            "喜剧", "爱情", "动作", "科幻", "动画", "悬疑", "犯罪", "惊悚", "冒险", "音乐", "历史",
            "奇幻", "恐怖", "战争", "传记", "歌舞", "武侠", "情色", "灾难", "西部", "纪录片", "短片"
    };
    private static final String[] TV_FORMS = {
            "喜剧", "爱情", "悬疑", "动画", "武侠", "古装", "家庭", "犯罪", "科幻", "恐怖", "历史",
            "战争", "动作", "冒险", "传记", "剧情", "奇幻", "惊悚", "灾难", "歌舞", "音乐"
    };
    private static final String[] SHOW_FORMS = {"真人秀", "脱口秀", "音乐", "歌舞"};
    private static final String[] PLATFORMS = {
            "腾讯视频", "爱奇艺", "优酷", "湖南卫视", "Netflix", "HBO", "BBC", "NHK", "CBS", "NBC", "tvN"
    };

    private static volatile OkHttpClient sClient;

    private DoubanSource() {
    }

    // ------------------------------------------------------------------ 识别

    /**
     * 是否为豆瓣导航源：type=3 的 JS 爬虫，且脚本地址指向豆瓣脚本
     * （{@code ./js/豆瓣.js} 或包含 douban；兼容 URL 编码后的路径）。
     */
    public static boolean isDouban(SourceBean sourceBean) {
        if (sourceBean == null || sourceBean.getType() != 3) return false;
        String api = sourceBean.getApi();
        String lowerApi = api.toLowerCase(Locale.ROOT);
        // 仅接管 JS 爬虫（.js），避免误命中同名 jar/csp 站点。
        boolean jsApi = lowerApi.endsWith(".js") || lowerApi.contains(".js?") || lowerApi.contains(".js/");
        if (!jsApi) return false;
        if (containsDouban(api)) return true;
        if (api.contains("%")) {
            try {
                String decoded = URLDecoder.decode(api, "UTF-8");
                if (containsDouban(decoded)) return true;
            } catch (Throwable ignored) {
            }
        }
        // 脚本地址被改名时，用 key/name 兜底（配置里的 key 为 drpy_js_豆瓣、名为「搜索 • 豆瓣」）。
        return containsDouban(sourceBean.getKey())
                || containsDouban(sourceBean.getName());
    }

    private static boolean containsDouban(String value) {
        if (TextUtils.isEmpty(value)) return false;
        return value.contains("\u8c46\u74e3") || value.toLowerCase(Locale.ROOT).contains("douban");
    }

    /** 是否支持该分类（与 js/豆瓣.js 的 CLASSES 一一对应）。 */
    public static boolean supportsCategory(String tid) {
        if (tid == null) return false;
        switch (tid) {
            case "interests":
            case "hot_gaia":
            case "tv_hot":
            case "show_hot":
            case "tv_animation":
            case "movie":
            case "tv":
            case "rank_list_movie":
            case "rank_list_tv":
                return true;
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------ 首页（分类 + 筛选 + 推荐）

    /** 等价 {@code 豆瓣.js homeContent()}，返回给 {@code SourceViewModel.sortJson()} 解析的 JSON。 */
    public static String homeJson() throws Exception {
        JSONObject data = fetch(API + "/subject_collection/subject_real_time_hotest/items?start=0&count=" + LIMIT + "&" + KEY);
        JSONArray rows = data.optJSONArray("subject_collection_items");
        JSONObject out = new JSONObject();
        out.put("class", classesJson());
        out.put("filters", filtersJson());
        out.put("list", cardsJson(rows));
        return out.toString();
    }

    private static JSONArray classesJson() throws Exception {
        JSONArray arr = new JSONArray();
        arr.put(clazz("interests", "我的豆瓣"));
        arr.put(clazz("hot_gaia", "热门电影"));
        arr.put(clazz("tv_hot", "热播剧集"));
        arr.put(clazz("show_hot", "热播综艺"));
        arr.put(clazz("tv_animation", "热门动漫"));
        arr.put(clazz("movie", "电影筛选"));
        arr.put(clazz("tv", "电视剧筛选"));
        arr.put(clazz("rank_list_movie", "电影榜单"));
        arr.put(clazz("rank_list_tv", "电视剧榜单"));
        return arr;
    }

    private static JSONObject clazz(String id, String name) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type_id", id);
        o.put("type_name", name);
        return o;
    }

    private static JSONObject filtersJson() throws Exception {
        JSONObject filters = new JSONObject();

        // interests：状态 / 形式 / 年代
        JSONArray interests = new JSONArray();
        interests.put(filterRow("status", "状态",
                new String[]{"想看", "在看", "看过"}, new String[]{"mark", "doing", "done"}));
        interests.put(filterRow("subtype_tag", "形式",
                new String[]{"全部", "电影", "电视"}, new String[]{"", "movie", "tv"}));
        interests.put(filterRow("year_tag", "年代",
                prepend("全部", YEARS), prepend("全部", YEARS)));
        filters.put("interests", interests);

        // hot_gaia：排序 / 地区
        JSONArray hotGaia = new JSONArray();
        hotGaia.put(filterRow("sort", "排序",
                new String[]{"热度", "最新", "评分"}, new String[]{"recommend", "time", "rank"}));
        hotGaia.put(filterRow("area", "地区",
                new String[]{"全部", "华语", "欧美", "韩国", "日本"},
                new String[]{"全部", "华语", "欧美", "韩国", "日本"}));
        filters.put("hot_gaia", hotGaia);

        // tv_hot：分类
        JSONArray tvHot = new JSONArray();
        tvHot.put(filterRow("type", "分类",
                new String[]{"综合", "国产剧", "欧美剧", "日剧", "韩剧", "动画"},
                new String[]{"tv_hot", "tv_domestic", "tv_american", "tv_japanese", "tv_korean", "tv_animation"}));
        filters.put("tv_hot", tvHot);

        // show_hot：分类
        JSONArray showHot = new JSONArray();
        showHot.put(filterRow("type", "分类",
                new String[]{"综合", "国内", "国外"},
                new String[]{"show_hot", "show_domestic", "show_foreign"}));
        filters.put("show_hot", showHot);

        // movie：类型 / 地区 / 排序 / 年代
        JSONArray movie = new JSONArray();
        movie.put(filterRow("类型", "类型",
                prepend("全部类型", MOVIE_TYPES), prepend("", MOVIE_TYPES)));
        movie.put(filterRow("地区", "地区",
                prepend("全部地区", MOVIE_AREAS), prepend("", MOVIE_AREAS)));
        movie.put(filterRow("sort", "排序",
                new String[]{"近期热度", "首映时间", "高分优先"}, new String[]{"T", "R", "S"}));
        movie.put(filterRow("年代", "年代",
                prepend("全部年代", YEARS), prepend("", YEARS)));
        filters.put("movie", movie);

        // tv：类型 / 电视剧形式 / 综艺形式 / 地区 / 排序 / 年代 / 平台
        JSONArray tv = new JSONArray();
        tv.put(filterRow("类型", "类型",
                new String[]{"不限", "电视剧", "综艺"}, new String[]{"", "电视剧", "综艺"}));
        tv.put(filterRow("电视剧形式", "电视剧形式",
                prepend("不限", TV_FORMS), prepend("", TV_FORMS)));
        tv.put(filterRow("综艺形式", "综艺形式",
                prepend("不限", SHOW_FORMS), prepend("", SHOW_FORMS)));
        tv.put(filterRow("地区", "地区",
                prepend("全部地区", TV_AREAS), prepend("", TV_AREAS)));
        tv.put(filterRow("sort", "排序",
                new String[]{"近期热度", "首播时间", "高分优先"}, new String[]{"T", "R", "S"}));
        tv.put(filterRow("年代", "年代",
                prepend("全部", YEARS), prepend("", YEARS)));
        tv.put(filterRow("平台", "平台",
                prepend("全部", PLATFORMS), prepend("", PLATFORMS)));
        filters.put("tv", tv);

        // rank_list_movie：榜单
        JSONArray rankMovie = new JSONArray();
        rankMovie.put(filterRow("榜单", "榜单",
                new String[]{"实时热门电影", "一周口碑电影榜", "豆瓣电影Top250"},
                new String[]{"movie_real_time_hotest", "movie_weekly_best", "movie_top250"}));
        filters.put("rank_list_movie", rankMovie);

        // rank_list_tv：榜单
        JSONArray rankTv = new JSONArray();
        rankTv.put(filterRow("榜单", "榜单",
                new String[]{"实时热门电视", "华语口碑剧集榜", "全球口碑剧集榜", "国内口碑综艺榜", "国外口碑综艺榜"},
                new String[]{"tv_real_time_hotest", "tv_chinese_best_weekly", "tv_global_best_weekly",
                        "show_chinese_best_weekly", "show_global_best_weekly"}));
        filters.put("rank_list_tv", rankTv);

        return filters;
    }

    private static JSONObject filterRow(String key, String name, String[] labels, String[] values) throws Exception {
        JSONObject row = new JSONObject();
        row.put("key", key);
        row.put("name", name);
        JSONArray valueArr = new JSONArray();
        int n = Math.min(labels.length, values.length);
        for (int i = 0; i < n; i++) {
            JSONObject item = new JSONObject();
            item.put("n", labels[i]);
            item.put("v", values[i]);
            valueArr.put(item);
        }
        row.put("value", valueArr);
        return row;
    }

    private static String[] prepend(String first, String[] rest) {
        String[] out = new String[rest.length + 1];
        out[0] = first;
        System.arraycopy(rest, 0, out, 1, rest.length);
        return out;
    }

    // ------------------------------------------------------------------ 分类列表

    /**
     * 等价 {@code 豆瓣.js categoryContent(tid, pg, filter, extend)}。
     *
     * @param tid  分类 id（CLASSES 里的 type_id）
     * @param page 页码，从 1 开始
     * @param ext  已生效的筛选（filterSelect：key=筛选项 key，value=选项值）
     */
    public static String categoryJson(String tid, int page, Map<String, String> ext) throws Exception {
        int p = Math.max(page, 1);
        long start = (long) (p - 1) * LIMIT;
        String eType = pick(ext, "type");
        String eSort = pick(ext, "sort");
        String eArea = pick(ext, "area");

        JSONObject data;
        JSONArray rows;
        if ("interests".equals(tid)) {
            String status = pick(ext, "status");
            if (status.isEmpty()) status = "mark";
            String subtype = pick(ext, "subtype_tag");
            String year = pick(ext, "year_tag");
            if (year.isEmpty()) year = "全部";
            String url = API + "/user/" + USER_ID + "/interests?type=movie&status=" + enc(status)
                    + "&subtype_tag=" + enc(subtype) + "&year_tag=" + enc(year)
                    + "&start=" + start + "&count=" + LIMIT + "&" + KEY;
            data = fetch(url);
            rows = new JSONArray();
            JSONArray interests = data.optJSONArray("interests");
            if (interests != null) {
                for (int i = 0; i < interests.length(); i++) {
                    JSONObject it = interests.optJSONObject(i);
                    JSONObject subject = it == null ? null : it.optJSONObject("subject");
                    if (subject != null) rows.put(subject);
                }
            }
        } else if ("hot_gaia".equals(tid)) {
            String area = eArea.isEmpty() ? "全部" : eArea;
            String sort = eSort.isEmpty() ? "recommend" : eSort;
            String url = API + "/movie/hot_gaia?area=" + enc(area) + "&sort=" + enc(sort)
                    + "&start=" + start + "&count=" + LIMIT + "&" + KEY;
            data = fetch(url);
            rows = optArray(data, "items");
        } else if ("tv_hot".equals(tid) || "show_hot".equals(tid) || "tv_animation".equals(tid)) {
            String type = eType.isEmpty() ? tid : eType;
            String url = API + "/subject_collection/" + enc(type) + "/items?start=" + start
                    + "&count=" + LIMIT + "&" + KEY;
            data = fetch(url);
            rows = optArray(data, "subject_collection_items");
        } else if ("rank_list_movie".equals(tid) || "rank_list_tv".equals(tid)) {
            String def = "rank_list_movie".equals(tid) ? "movie_real_time_hotest" : "tv_real_time_hotest";
            String rank = pick(ext, "榜单");
            if (rank.isEmpty()) rank = def;
            String url = API + "/subject_collection/" + enc(rank) + "/items?start=" + start
                    + "&count=" + LIMIT + "&" + KEY;
            data = fetch(url);
            rows = optArray(data, "subject_collection_items");
        } else if ("movie".equals(tid) || "tv".equals(tid)) {
            String sort = eSort.isEmpty() ? "T" : eSort;
            JSONObject cats = new JSONObject();
            StringBuilder tags = new StringBuilder();
            if ("movie".equals(tid)) {
                cats.put("类型", pick(ext, "类型"));
                cats.put("地区", pick(ext, "地区"));
                appendTag(tags, pick(ext, "类型"));
                appendTag(tags, pick(ext, "地区"));
                appendTag(tags, pick(ext, "年代"));
            } else {
                String form = pick(ext, "电视剧形式");
                if (form.isEmpty()) form = pick(ext, "综艺形式");
                cats.put("类型", pick(ext, "类型"));
                cats.put("形式", form);
                cats.put("地区", pick(ext, "地区"));
                appendTag(tags, pick(ext, "类型"));
                appendTag(tags, pick(ext, "电视剧形式"));
                appendTag(tags, pick(ext, "综艺形式"));
                appendTag(tags, pick(ext, "地区"));
                appendTag(tags, pick(ext, "年代"));
                appendTag(tags, pick(ext, "平台"));
            }
            String url = API + "/" + tid + "/recommend?tags=" + enc(tags.toString())
                    + "&sort=" + enc(sort) + "&refresh=0&selected_categories=" + enc(cats.toString())
                    + "&start=" + start + "&count=" + LIMIT + "&" + KEY;
            data = fetch(url);
            rows = optArray(data, "items");
        } else {
            throw new IllegalArgumentException("unsupported douban category: " + tid);
        }

        return resultJson(data, rows, p).toString();
    }

    /** Android org.json 的 optString 对显式 null 会返回 "null"，这里显式判空。 */
    private static String str(JSONObject obj, String key) {
        if (obj == null || obj.isNull(key)) return "";
        String v = obj.optString(key, "");
        return "null".equals(v) ? "" : v;
    }

    private static JSONArray optArray(JSONObject obj, String key) {
        JSONArray arr = obj == null ? null : obj.optJSONArray(key);
        return arr == null ? new JSONArray() : arr;
    }

    private static void appendTag(StringBuilder sb, String value) {
        if (value == null || value.isEmpty()) return;
        if (sb.length() > 0) sb.append(',');
        sb.append(value);
    }

    private static String pick(Map<String, String> ext, String key) {
        if (ext == null) return "";
        String value = ext.get(key);
        return value == null ? "" : value;
    }

    private static JSONObject resultJson(JSONObject data, JSONArray rows, int page) throws Exception {
        JSONArray list = cardsJson(rows);
        int total = data == null ? 0 : data.optInt("total", 0);
        if (total <= 0) total = list.length();
        int pagecount = (int) Math.ceil(total / (double) LIMIT);
        if (pagecount <= 0) pagecount = 1;
        JSONObject out = new JSONObject();
        out.put("page", page);
        out.put("pagecount", pagecount);
        out.put("limit", LIMIT);
        out.put("total", total);
        out.put("list", list);
        return out;
    }

    /** 与脚本 resultOf/cardOf 一致：只保留 type 为 movie/tv 且片名非空的条目。 */
    private static JSONArray cardsJson(JSONArray rows) throws Exception {
        JSONArray cards = new JSONArray();
        if (rows == null) return cards;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject item = rows.optJSONObject(i);
            if (item == null) continue;
            String type = str(item, "type");
            if (!"movie".equals(type) && !"tv".equals(type)) continue;
            String name = str(item, "title");
            if (name.isEmpty()) {
                JSONObject target = item.optJSONObject("target");
                if (target != null) name = str(target, "title");
            }
            if (name.isEmpty()) continue;
            JSONObject card = new JSONObject();
            card.put("vod_id", "msearch:" + name);
            card.put("vod_name", name);
            card.put("vod_pic", picOf(item));
            card.put("vod_remarks", remarkOf(item));
            cards.put(card);
        }
        return cards;
    }

    private static String picOf(JSONObject item) {
        String url = "";
        Object pic = item.opt("pic");
        if (pic instanceof String) {
            url = (String) pic;
        } else if (pic instanceof JSONObject) {
            JSONObject p = (JSONObject) pic;
            url = str(p, "normal");
            if (url.isEmpty()) url = str(p, "large");
        }
        if (url.isEmpty()) url = str(item, "img");
        if (url.isEmpty()) url = str(item, "cover_url");
        return url.isEmpty() ? "" : url + PIC_REFERER;
    }

    private static String remarkOf(JSONObject item) {
        String rating = "";
        JSONObject r = item.optJSONObject("rating");
        if (r != null && !r.isNull("value")) {
            Object raw = r.opt("value");
            String v = raw == null ? "" : String.valueOf(raw);
            // 与脚本 `item.rating && item.rating.value ? ... : ""` 一致：0 / 空 视为无评分
            if ("0".equals(v) || "0.0".equals(v)) v = "";
            if (!v.isEmpty() && !"null".equals(v)) rating = v + " ";
        }
        List<String> honors = new ArrayList<>();
        JSONArray honorArr = item.optJSONArray("honor_infos");
        if (honorArr != null) {
            for (int i = 0; i < honorArr.length(); i++) {
                JSONObject h = honorArr.optJSONObject(i);
                if (h == null) continue;
                String title = str(h, "title");
                if (!title.isEmpty()) honors.add(title);
            }
        }
        StringBuilder sb = new StringBuilder(rating);
        for (int i = 0; i < honors.size(); i++) {
            if (i > 0) sb.append(' ');
            sb.append(honors.get(i));
        }
        return sb.toString().trim();
    }

    // ------------------------------------------------------------------ 网络

    private static OkHttpClient client() {
        OkHttpClient c = sClient;
        if (c == null) {
            synchronized (DoubanSource.class) {
                c = sClient;
                if (c == null) {
                    c = new OkHttpClient.Builder()
                            .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
                            .readTimeout(IO_TIMEOUT_S, TimeUnit.SECONDS)
                            .writeTimeout(IO_TIMEOUT_S, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(true)
                            .build();
                    sClient = c;
                }
            }
        }
        return c;
    }

    private static JSONObject fetch(String url) throws Exception {
        IOException lastIo = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            Response resp = null;
            try {
                Request request = new Request.Builder()
                        .url(url)
                        .header("User-Agent", UA)
                        .header("Referer", REFERER)
                        .get()
                        .build();
                try {
                    resp = client().newCall(request).execute();
                } catch (IOException e) {
                    // 仅网络层失败重试一次
                    lastIo = e;
                    continue;
                }
                if (!resp.isSuccessful()) {
                    int code = resp.code();
                    IOException ioe = new IOException("HTTP " + code);
                    if (code >= 500 && attempt == 0) {
                        // 5xx 重试一次；4xx 直接失败，交给调用方回退 JS
                        lastIo = ioe;
                        continue;
                    }
                    throw ioe;
                }
                ResponseBody body = resp.body();
                String text = body == null ? "" : body.string();
                if (TextUtils.isEmpty(text)) throw new IOException("empty body");
                // JSON 解析失败直接抛出，不重试
                return new JSONObject(text);
            } finally {
                if (resp != null) {
                    try {
                        resp.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        throw lastIo != null ? lastIo : new IOException("douban fetch failed");
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }
}
