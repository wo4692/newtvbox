package com.github.tvbox.osc.pin.health;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;

import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * v3.1.32 直链探测（只探测，不使用、不缓存、不回传可播放直链给播放器 —— 定案①）。
 *
 * <p>判定原则「有充分证据才判不可用」：</p>
 * <ul>
 *   <li><b>可用(1)</b>：HEAD 200/206 且 Content-Length&gt;0 且类型非 HTML/JSON；
 *       或 GET(Range 0-1023) 200/206 且首段不是 HTML/JSON/失效文本；m3u8 含 {@code #EXTM3U}
 *       且有 {@code #EXTINF} 或非注释 URI 行；</li>
 *   <li><b>不可用(-1)</b>：404/410；空 body 且 length=0；m3u8 200 但无 {@code #EXTM3U}；
 *       body 是 HTML 登录/验证/拦截页；带「已过期/已取消/不存在/失效」类失效文本的 403；</li>
 *   <li><b>未确认(0)</b>：401/403 需鉴权、超时、连接重置、5xx（一律不判死）。</li>
 * </ul>
 *
 * <p>独立 OkHttpClient（连接/读取各 8s、允许自动跟随 301/302/307、跨域不禁用 header），
 * header 一律「原样」使用 play 结果下发的 header（仅补一个浏览器 UA 兜底）。</p>
 */
public final class HealthProbe {

    public static final int OK = 1;
    public static final int UNKNOWN = 0;
    public static final int FAILED = -1;

    private static final long CONNECT_TIMEOUT_S = 8L;
    /** HP-4：读超时放宽到 10s（连接保持 8s），保证 8~10s 的慢速源不被误杀。 */
    private static final long READ_TIMEOUT_S = 10L;
    private static final int RANGE_BYTES = 1024;
    private static final int M3U8_BYTES = 64 * 1024;

    private static volatile OkHttpClient client;

    private HealthProbe() {
    }

    /**
     * 探测结果：{@code verdict} 1=可用 / 0=未确认 / -1=不可用，附带证据标记，
     * 由 {@link SourceHealthTester} 结合 playKind（云盘 / parse 型）做最终裁决。
     */
    public static final class ProbeResult {
        public int verdict = UNKNOWN;
        public String reason = "";
        public String resolvedUrl = "";
        public int httpCode;
        public boolean authDenied;
        public boolean hasSetCookie;
        public boolean notFound;
        public boolean emptyBody;
        public boolean missingM3u8;
        public boolean htmlBlocked;
        public boolean expiredText;
        /** 建连阶段 IO 异常（可快速重试）。 */
        public boolean ioError;
        /** 读取响应体阶段超时/连接重置（不可当「空 body」判死）。 */
        public boolean readError;
    }

    private static final class Head {
        int code;
        long length = -1L;
        String contentType = "";
        boolean setCookie;
        boolean ioError;
    }

    private static final class Get {
        int code;
        long length = -1L;
        String contentType = "";
        boolean setCookie;
        boolean ioError;
        /** S1：读 body 超时/连接重置。绝不能当「body 为空」判不可用。 */
        boolean readError;
        String finalUrl = "";
        byte[] body = new byte[0];

        String text() {
            if (body == null || body.length == 0) return "";
            return new String(body, Charset.forName("UTF-8"));
        }
    }

    private static final class ReadResult {
        byte[] data = new byte[0];
        boolean error;
    }

    public static ProbeResult probe(String url, HashMap<String, String> header, boolean m3u8Hint) {
        ProbeResult r = new ProbeResult();
        String target = url == null ? "" : url.trim();
        r.resolvedUrl = target;
        if (TextUtils.isEmpty(target) || !isHttp(target)) {
            r.reason = "地址无效";
            return r;
        }
        boolean m3u8 = m3u8Hint || isM3u8Url(target);
        if (!m3u8) {
            Head head = head(target, header);
            if ((head.code == 200 || head.code == 206) && head.length > 0
                    && !isHtmlType(head.contentType) && !isJsonType(head.contentType)) {
                r.httpCode = head.code;
                r.verdict = OK;
                r.reason = "直链可用";
                return r;
            }
            // HP-4：HEAD 404/410 也不再直接判死（CDN/WAF 常对 HEAD 误答），一律降级 GET Range 复核一次，
            // 只有 GET 仍 404/410 才 FAILED；403/405/501、缺长度、类型可疑、IO 异常同样降级复核。
        }
        Get get = get(target, header, m3u8 ? M3U8_BYTES : RANGE_BYTES);
        r.httpCode = get.code;
        r.hasSetCookie = get.setCookie;
        if (!TextUtils.isEmpty(get.finalUrl)) r.resolvedUrl = get.finalUrl;
        if (get.ioError) {
            r.ioError = true;
            r.reason = "连接失败";
            return r;
        }
        // S1：读超时/连接重置 → 一律 UNKNOWN，绝不当「body 为空」判不可用（慢速源误杀）
        if (get.readError) {
            r.readError = true;
            r.reason = "读取超时";
            return r;
        }
        if (get.code == 404 || get.code == 410) {
            r.notFound = true;
            r.verdict = FAILED;
            r.reason = "地址不存在(" + get.code + ")";
            return r;
        }
        if (get.code == 401 || get.code == 403) {
            r.authDenied = true;
            if (containsExpiredText(get.text())) {
                r.expiredText = true;
                r.verdict = FAILED;
                r.reason = "链接已失效";
                return r;
            }
            r.reason = "需要鉴权(" + get.code + ")";
            return r;
        }
        if (get.code >= 500) {
            r.reason = "服务端异常(" + get.code + ")";
            return r;
        }
        // HP-4：416（Range 不被接受）不再当「内容为空」判死，一律 UNKNOWN
        if (get.code == 416) {
            r.reason = "范围请求被拒(416)";
            return r;
        }
        if (get.code != 200 && get.code != 206) {
            r.reason = "响应异常(" + get.code + ")";
            return r;
        }
        String text = get.text();
        if (m3u8) {
            // HP-1：HTML 伪装（即使正文里塞了 #EXTM3U）一律判不可用
            if (containsHtmlTag(text)) {
                r.htmlBlocked = true;
                r.verdict = FAILED;
                r.reason = "返回网页非 m3u8";
                return r;
            }
            if (get.body.length == 0) {
                r.emptyBody = true;
                r.verdict = FAILED;
                r.reason = "m3u8 内容为空";
                return r;
            }
            // HP-1：去 BOM / 空行后「首有效行」必须是 #EXTM3U
            if (!startsWithExtM3u(text)) {
                r.missingM3u8 = true;
                r.verdict = FAILED;
                r.reason = "非有效 m3u8";
                return r;
            }
            if (containsIgnoreCase(text, "#EXTINF") || hasUriLine(text)) {
                r.verdict = OK;
                r.reason = "m3u8 可用";
            } else {
                r.reason = "m3u8 无分片";
            }
            return r;
        }
        if (get.body.length == 0) {
            if (get.length <= 0L) {
                r.emptyBody = true;
                r.verdict = FAILED;
                r.reason = "内容为空";
            } else {
                r.reason = "未取到内容";
            }
            return r;
        }
        if (looksLikeHtml(text)) {
            r.htmlBlocked = true;
            r.verdict = FAILED;
            r.reason = "返回登录/验证页";
            return r;
        }
        if (looksLikeJson(text)) {
            r.verdict = FAILED;
            r.reason = "返回 JSON 非视频";
            return r;
        }
        if (containsExpiredText(text)) {
            r.expiredText = true;
            r.verdict = FAILED;
            r.reason = "链接已失效";
            return r;
        }
        r.verdict = OK;
        r.reason = "直链可用";
        return r;
    }

    // ---------------- 网络 ----------------

    private static Head head(String url, HashMap<String, String> header) {
        Head h = new Head();
        Response resp = null;
        try {
            Request.Builder rb = new Request.Builder().url(url).head();
            applyHeaders(rb, header);
            resp = client().newCall(rb.build()).execute();
            h.code = resp.code();
            ResponseBody body = resp.body();
            h.length = body == null ? -1L : body.contentLength();
            h.contentType = safe(resp.header("Content-Type"));
            h.setCookie = !TextUtils.isEmpty(resp.header("Set-Cookie"));
        } catch (Throwable th) {
            h.ioError = true;
        } finally {
            close(resp);
        }
        return h;
    }

    private static Get get(String url, HashMap<String, String> header, int maxBytes) {
        Get g = new Get();
        Response resp = null;
        try {
            Request.Builder rb = new Request.Builder().url(url).get();
            applyHeaders(rb, header);
            // Range 必须在 applyHeaders 之后设置：探测只需要首段，且不能被 play 下发的 header 覆盖
            rb.header("Range", "bytes=0-" + Math.max(1, maxBytes));
            resp = client().newCall(rb.build()).execute();
            g.code = resp.code();
            g.contentType = safe(resp.header("Content-Type"));
            g.setCookie = !TextUtils.isEmpty(resp.header("Set-Cookie"));
            g.finalUrl = resp.request() == null || resp.request().url() == null
                    ? "" : resp.request().url().toString();
            ResponseBody body = resp.body();
            g.length = body == null ? -1L : body.contentLength();
            ReadResult read = readBytes(body, maxBytes);
            g.body = read.data;
            if (read.error) g.readError = true;
        } catch (Throwable th) {
            g.ioError = true;
        } finally {
            close(resp);
        }
        return g;
    }

    /** S1：读异常必须回报给调用方（readError），绝不能静默返回空数组让上层按「空 body」判死。 */
    private static ReadResult readBytes(ResponseBody body, int maxBytes) {
        ReadResult result = new ReadResult();
        if (body == null || maxBytes <= 0) return result;
        InputStream in = null;
        try {
            in = body.byteStream();
            byte[] buf = new byte[maxBytes];
            int off = 0;
            while (off < maxBytes) {
                int n = in.read(buf, off, maxBytes - off);
                if (n <= 0) break;
                off += n;
            }
            if (off == maxBytes) {
                result.data = buf;
                return result;
            }
            byte[] out = new byte[Math.max(off, 0)];
            System.arraycopy(buf, 0, out, 0, off);
            result.data = out;
            return result;
        } catch (Throwable th) {
            result.error = true;
            result.data = new byte[0];
            return result;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void close(Response resp) {
        if (resp == null) return;
        try {
            resp.close();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把 play 结果下发的 header 原样带上（只做 UA / Accept 兜底，不覆盖已下发的同名头）。
     */
    private static void applyHeaders(Request.Builder rb, HashMap<String, String> header) {
        boolean hasUa = false;
        boolean hasAccept = false;
        if (header != null) {
            for (Map.Entry<String, String> e : header.entrySet()) {
                if (e == null || TextUtils.isEmpty(e.getKey())) continue;
                String name = e.getKey();
                String value = e.getValue() == null ? "" : e.getValue();
                if (!isLegalHeader(name, value)) continue;
                if ("user-agent".equalsIgnoreCase(name)) hasUa = true;
                if ("accept".equalsIgnoreCase(name)) hasAccept = true;
                rb.header(name, value);
            }
        }
        if (!hasUa) rb.header("User-Agent", PinConfig.UA);
        if (!hasAccept) rb.header("Accept", "*/*");
    }

    private static boolean isLegalHeader(String name, String value) {
        if (TextUtils.isEmpty(name)) return false;
        return name.indexOf(':') < 0 && name.indexOf('\n') < 0 && name.indexOf('\r') < 0
                && value.indexOf('\n') < 0 && value.indexOf('\r') < 0;
    }

    private static synchronized OkHttpClient client() {
        if (client != null) return client;
        OkHttpClient base = null;
        try {
            base = com.github.catvod.net.OkHttp.client();
        } catch (Throwable ignored) {
        }
        OkHttpClient.Builder b = base == null ? new OkHttpClient.Builder() : base.newBuilder();
        b.connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
                .writeTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(true);
        client = b.build();
        return client;
    }

    // ---------------- 内容判定 ----------------

    public static boolean isHttp(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String u = url.trim().toLowerCase(Locale.ROOT);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    public static boolean isM3u8Url(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String u = url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q > 0) u = u.substring(0, q);
        return u.contains(".m3u8") || u.contains(".m3u");
    }

    private static boolean isHtmlType(String contentType) {
        if (TextUtils.isEmpty(contentType)) return false;
        String t = contentType.toLowerCase(Locale.ROOT);
        return t.contains("text/html") || t.contains("xhtml");
    }

    private static boolean isJsonType(String contentType) {
        if (TextUtils.isEmpty(contentType)) return false;
        return contentType.toLowerCase(Locale.ROOT).contains("json");
    }

    /** 正文是否含 HTML 标签（忽略大小写，不做 #EXTM3U 豁免）。 */
    private static boolean containsHtmlTag(String text) {
        if (TextUtils.isEmpty(text)) return false;
        String head = text.length() > 4096 ? text.substring(0, 4096) : text;
        String lower = head.toLowerCase(Locale.ROOT);
        return lower.contains("<!doctype") || lower.contains("<html") || lower.contains("<head>")
                || lower.contains("<body") || lower.contains("<script");
    }

    private static boolean looksLikeHtml(String text) {
        if (TextUtils.isEmpty(text)) return false;
        if (text.contains("#EXTM3U")) return false;
        if (containsHtmlTag(text)) return true;
        String head = text.length() > 4096 ? text.substring(0, 4096) : text;
        return head.contains("请登录") || head.contains("请先登录") || head.contains("验证码")
                || head.contains("安全验证") || head.contains("人机验证") || head.contains("扫码登录");
    }

    /**
     * HP-1：去 BOM / 空行后的「首有效行」必须是 {@code #EXTM3U}，
     * 仅正文里出现 {@code #EXTM3U} 字样不算合法 m3u8。
     */
    private static boolean startsWithExtM3u(String text) {
        if (TextUtils.isEmpty(text)) return false;
        for (String line : text.split("\r?\n")) {
            String s = stripBom(line == null ? "" : line).trim();
            if (s.isEmpty()) continue;
            return s.toUpperCase(Locale.ROOT).startsWith("#EXTM3U");
        }
        return false;
    }

    private static String stripBom(String s) {
        if (s == null || s.isEmpty()) return "";
        int i = 0;
        while (i < s.length() && (s.charAt(i) == '\uFEFF' || s.charAt(i) == '\uFFFE')) i++;
        return i == 0 ? s : s.substring(i);
    }

    private static boolean containsIgnoreCase(String text, String needle) {
        if (TextUtils.isEmpty(text) || TextUtils.isEmpty(needle)) return false;
        return text.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    private static boolean looksLikeJson(String text) {
        if (TextUtils.isEmpty(text)) return false;
        String t = text.trim();
        return t.startsWith("{") || t.startsWith("[");
    }

    /** 失效类文本（云盘/分享链接常见）：仅在明确出现时才作为不可用证据。 */
    private static boolean containsExpiredText(String text) {
        if (TextUtils.isEmpty(text)) return false;
        String t = text.length() > 4096 ? text.substring(0, 4096) : text;
        String lower = t.toLowerCase(Locale.ROOT);
        return t.contains("已取消") || t.contains("已过期") || t.contains("已失效")
                || t.contains("不存在") || t.contains("分享失效") || t.contains("链接失效")
                || t.contains("文件已删除") || t.contains("内容已删除")
                || lower.contains("expired") || lower.contains("has been cancelled")
                || lower.contains("is not found") || lower.contains("deleted");
    }

    private static boolean hasUriLine(String text) {
        if (TextUtils.isEmpty(text)) return false;
        for (String line : text.split("\r?\n")) {
            String t = line == null ? "" : line.trim();
            if (t.isEmpty() || t.charAt(0) == '#') continue;
            return true;
        }
        return false;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
