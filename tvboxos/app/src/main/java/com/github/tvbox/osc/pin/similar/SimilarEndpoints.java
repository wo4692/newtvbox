package com.github.tvbox.osc.pin.similar;

import android.net.Uri;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import okhttp3.HttpUrl;

/**
 * 相似影片只读端点的访问白名单（v3.1.36）。
 *
 * <p>合规铁律：</p>
 * <ul>
 *   <li>唯一允许出网口：{@code GET https://api.truegrid.cc.cd/v1/similar}，
 *       基址固定为 {@link #BASE}，与 {@code PinConfig.DEF_PIN_BASE} 一致，
 *       <b>绝不读取 {@code HawkConfig.API_URL} 或 {@code PinConfig.pinBase()}</b>；</li>
 *   <li>绝不接入用户库 / 账号 / 个性化：{@code /v1/auth/*}、{@code /v1/user/*}、
 *       {@code /v1/marks}、{@code /v1/taste/*}、{@code /v1/recommend*}、{@code /v1/ops/*}；</li>
 *   <li>绝不接入 {@code /v1/videos/embed}、{@code /v1/home/grid}；</li>
 *   <li>禁传 {@code uid / user_id / hide_states / exclude / token / cf-ipcountry}，
 *       大小写不敏感，并做 URL 解码与嵌套（JSON/子参数）防御；</li>
 *   <li>不伪造 {@code CF-IPCountry} 请求头，不绕过服务端 {@code CN_HIDDEN_IDS}。</li>
 * </ul>
 */
public final class SimilarEndpoints {

    /** 固定基址，不随设置页或 {@code HawkConfig.API_URL} 变化。 */
    public static final String BASE = "https://api.truegrid.cc.cd";
    public static final String PATH = "/v1/similar";
    public static final int LIMIT = 10;
    public static final String LANG = "zh";

    /** 仅允许此 GET 路径。 */
    public static final Set<String> ALLOWED_GET = Collections.unmodifiableSet(
            new HashSet<String>(Collections.singletonList(PATH)));

    /** 拒绝前缀（含用户库/账号/个性化/嵌入/首页网格/运维）。 */
    public static final List<String> DENIED_PREFIXES = Collections.unmodifiableList(
            Arrays.asList(
                    "/v1/auth",
                    "/v1/user",
                    "/v1/marks",
                    "/v1/taste",
                    "/v1/recommend",
                    "/v1/ops",
                    "/v1/embed",
                    "/v1/videos/embed",
                    "/v1/home/grid"));

    /** 禁传参数名（大小写不敏感）。 */
    private static final String[] FORBIDDEN_QUERY_KEYS = {
            "uid", "user_id", "hide_states", "exclude", "token", "cf-ipcountry"
    };

    private SimilarEndpoints() {
    }

    /** 字符串 query 版白名单校验：{@code query} 可为 null 或空串。 */
    public static boolean isAllowed(String path, String query) {
        String p = safe(path).trim();
        if (!ALLOWED_GET.contains(p)) return false;
        if (p.indexOf('?') >= 0 || p.indexOf('#') >= 0 || p.indexOf('\\') >= 0
                || p.contains("//") || p.contains("..") || p.contains("@")) {
            return false;
        }
        for (String denied : DENIED_PREFIXES) {
            if (p.equals(denied) || p.startsWith(denied + "/")) return false;
        }
        return isQueryAllowed(query);
    }

    /** Map query 版白名单校验（仅供内部单测/复用；实际出网只按固定三参构造）。 */
    public static boolean isAllowed(String path, Map<String, String> query) {
        if (!isAllowed(path, (String) null)) return false;
        if (query == null || query.isEmpty()) return true;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : query.entrySet()) {
            if (e == null || e.getKey() == null) continue;
            if (sb.length() > 0) sb.append('&');
            sb.append(e.getKey()).append('=').append(e.getValue() == null ? "" : e.getValue());
        }
        return isQueryAllowed(sb.toString());
    }

    /** 禁传参数检查：原始串与 URL 解码串双检，并防嵌套 JSON / 子参数伪装。 */
    private static boolean isQueryAllowed(String query) {
        if (query == null) return true;
        String raw = query.trim().toLowerCase(Locale.ROOT);
        if (raw.isEmpty()) return true;
        String decoded = raw;
        try {
            decoded = Uri.decode(raw);
        } catch (Throwable ignored) {
        }
        // 嵌套防御：解码串与原始串中，凡出现禁用 key 作为键名（= / : / 引号包裹）一律拒绝
        for (String key : FORBIDDEN_QUERY_KEYS) {
            if (containsKey(raw, key) || containsKey(decoded, key)) return false;
        }
        // 白名单参数：只允许 id / limit / lang
        String[] pairs = decoded.split("&");
        for (String pair : pairs) {
            if (pair == null || pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = (eq >= 0 ? pair.substring(0, eq) : pair).trim();
            if (!"id".equals(k) && !"limit".equals(k) && !"lang".equals(k)) return false;
        }
        return true;
    }

    private static boolean containsKey(String haystack, String key) {
        if (haystack == null || haystack.isEmpty()) return false;
        if (haystack.contains(key + "=") || haystack.contains(key + "%3d")
                || haystack.contains("\"" + key + "\"") || haystack.contains(key + ":")) {
            return true;
        }
        // 形如 &uid / ?uid 后无值也算命中
        return haystack.contains("&" + key) || haystack.contains("?" + key);
    }

    /**
     * 构造唯一合法的相似影片 URL。任何校验不通过直接返回 null，调用方必须放弃出网。
     */
    public static String buildSimilarUrl(long signedId, int limit, String lang) {
        if (signedId == 0L || signedId == Long.MIN_VALUE) return null;
        int lim = limit <= 0 ? LIMIT : Math.min(limit, LIMIT);
        String lg = lang == null ? "" : lang.trim().toLowerCase(Locale.ROOT);
        if (!LANG.equals(lg)) return null;

        HttpUrl base = HttpUrl.parse(BASE + PATH);
        if (base == null) return null;
        HttpUrl.Builder b = base.newBuilder()
                .addQueryParameter("id", String.valueOf(signedId))
                .addQueryParameter("limit", String.valueOf(lim))
                .addQueryParameter("lang", LANG);
        String url = b.build().toString();
        int q = url.indexOf('?');
        if (q < 0) return null;
        if (!isAllowed(PATH, url.substring(q + 1))) return null;
        return url;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
