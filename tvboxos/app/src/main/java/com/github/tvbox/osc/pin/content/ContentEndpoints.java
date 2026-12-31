package com.github.tvbox.osc.pin.content;

import android.text.TextUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 自有内容库只读端点白名单（合规护栏）。
 *
 * <p>APP 内置固定只读地址，绝不读取用户可配置的播放源地址；库内不放播放源接口、订阅、URL、端口、
 * 其它客户端或配置仓库；绝不接入用户库 / 账号 / 个性化接口，也不伪造 {@code CF-IPCountry}、
 * 不绕过服务端 {@code CN_HIDDEN_IDS}。</p>
 */
public final class ContentEndpoints {

    /** 固定只读内容库地址；与播放源配置（HawkConfig.API_URL）彻底隔离。 */
    public static final String BASE = "https://api.truegrid.cc.cd";

    /** 允许 GET 的精确路径。 */
    private static final Set<String> ALLOWED_GET = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "/v1/hot",
            "/v1/hot/search",
            "/v1/charts",
            "/v1/meta/filter-options",
            "/v1/works/options",
            "/v1/i18n/tags",
            "/v1/search",
            "/v1/works/search",
            "/v1/person/search",
            "/v1/person/detail"
    )));

    /** 允许 POST 的精确路径（仅只读查询语义，不含任何写操作）。 */
    private static final Set<String> ALLOWED_POST = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "/v1/filter/query",
            "/v1/filter/count",
            "/v1/filter/facets"
    )));

    /** 明确禁止的路径前缀（含用户库、账号、个性化、运维、嵌入源与首页网格）。 */
    private static final String[] DENIED_PREFIXES = {
            "/v1/videos/embed",
            "/v1/home/grid",
            "/v1/auth/",
            "/v1/user/",
            "/v1/marks",
            "/v1/taste/",
            "/v1/recommend",
            "/v1/ops/",
            "/v1/coldstart/",
            "/v1/rec/",
            "/v1/pair/",
            "/v1/feedback/",
            "/v1/entity/",
            "/v1/works/master"
    };

    /** 请求层禁传的查询参数（含用户侧身份与排除已看开关）。 */
    private static final Set<String> FORBIDDEN_QUERY_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "uid", "user_id", "userid", "hide_states", "exclude", "token",
            "cf-ipcountry", "cn_hidden_ids", "preferred_regions", "ui_lang"
    )));

    /** 请求层禁传的 JSON body 字段（含用户库 marks / 排除条件）。 */
    private static final Set<String> FORBIDDEN_BODY_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "uid", "user_id", "userid", "hide_states", "exclude", "token", "marks"
    )));

    private ContentEndpoints() {
    }

    /**
     * 判定路径是否在只读影视白名单内。
     * {@code /v1/movies/{±id}} 仅允许纯整数（含负号）尾段；其余必须精确匹配。
     */
    public static boolean isAllowed(String path) {
        return isAllowed(path, false);
    }

    /** {@code post=true} 时仅放行只读 POST 查询白名单。 */
    public static boolean isAllowed(String path, boolean post) {
        String p = normalize(path);
        if (p == null) return false;
        for (String denied : DENIED_PREFIXES) {
            if (p.equals(denied) || p.startsWith(denied)) return false;
        }
        if (post) return ALLOWED_POST.contains(p);
        if (ALLOWED_GET.contains(p)) return true;
        if (p.startsWith("/v1/movies/")) {
            String tail = p.substring("/v1/movies/".length());
            return isSignedLong(tail);
        }
        return false;
    }

    /** 是否为显式禁止的端点（供审计与日志区分「显式拒绝」与「不在白名单」）。 */
    public static boolean isExplicitlyDenied(String path) {
        String p = normalize(path);
        if (p == null) return false;
        for (String denied : DENIED_PREFIXES) {
            if (p.equals(denied) || p.startsWith(denied)) return true;
        }
        return false;
    }

    /** 是否在请求参数黑名单中（大小写不敏感）。 */
    public static boolean isForbiddenQueryKey(String key) {
        return FORBIDDEN_QUERY_KEYS.contains(normalizeKey(key));
    }

    /** 是否在 JSON body 字段黑名单中（大小写不敏感）。 */
    public static boolean isForbiddenBodyKey(String key) {
        return FORBIDDEN_BODY_KEYS.contains(normalizeKey(key));
    }

    public static String normalize(String path) {
        if (TextUtils.isEmpty(path)) return null;
        String p = path.trim();
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        if (!p.startsWith("/")) return null;
        if (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        if (p.contains("..") || p.contains("\\")) return null;
        return p;
    }

    private static String normalizeKey(String key) {
        return key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isSignedLong(String s) {
        if (TextUtils.isEmpty(s)) return false;
        int start = s.charAt(0) == '-' ? 1 : 0;
        if (start >= s.length()) return false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        try {
            Long.parseLong(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
