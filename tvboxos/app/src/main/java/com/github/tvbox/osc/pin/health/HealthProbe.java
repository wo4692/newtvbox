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
 * <p>v3.1.42 三态（<b>均不控制条目隐藏</b>，仅排序与原因提示）：</p>
 * <ul>
 *   <li><b>可用(1)</b>：HEAD 200/206 且 Content-Length&gt;0 且类型非 HTML/JSON；
 *       或 GET(Range 0-1023) 200/206 且首段不是 HTML/JSON/失效文本；m3u8 含 {@code #EXTM3U}
 *       且有 {@code #EXTINF} 或非注释 URI 行；</li>
 *   <li><b>确凿失败(-1)</b>：仅 404/410、空 body、非视频 HTML/JSON 页、失效文本、
 *       非有效 m3u8（HTML 伪装/缺 #EXTM3U/空清单）；</li>
 *   <li><b>未验证(0，默认)</b>：401/403/416/5xx/其它非 200 响应、超时、读超时、
 *       DNS/SSL/IO 异常，保留明确 {@link ProbeResult#reason} 交用户点击试播，不缓存。</li>
 * </ul>
 *
 * <p>client 与播放器同口径：{@code OkGoHelper.getItvClient()} 派生（同 DNS/hosts/SSL/代理/重定向），
 * 连接 10s / 读 12s / 写 12s（测速 client 连接 5s、读 2s）；header 一律「原样」使用 play
 * 结果下发的 header（仅补一个浏览器 UA 兜底）。</p>
 */
public final class HealthProbe {

    public static final int OK = 1;
    /** 确凿死链（404/410/空 body/非视频 HTML/JSON/失效文本/非有效 m3u8）。 */
    public static final int FAILED = -1;
    /** v3.1.42：未验证（证据不足，默认结论；排末尾、不缓存、不隐藏）。 */
    public static final int UNVERIFIED = 0;
    /** @deprecated v3.1.40 兼容旧引用；v3.1.42 请使用 {@link #UNVERIFIED}。 */
    @Deprecated
    public static final int UNKNOWN = UNVERIFIED;

    /** v3.1.40 M1：连接 10s / 读 12s / 写 12s（20s 会让 4 并发队列被拖到 80s+）。 */
    private static final long CONNECT_TIMEOUT_S = 10L;
    private static final long READ_TIMEOUT_S = 12L;
    private static final long WRITE_TIMEOUT_S = 12L;
    /** v3.1.40 M2：测速 client 连接超时单独收紧到 5s（不复用主探测超时）。 */
    private static final long SPEED_CONNECT_TIMEOUT_S = 5L;
    private static final int RANGE_BYTES = 1024;
    private static final int M3U8_BYTES = 64 * 1024;
    /** v3.1.40 测速：最多读 512KB、墙钟 2s 截止；阈值 快≥800KB/s、中≥200KB/s、慢&lt;200KB/s。 */
    private static final int SPEED_BYTES = 512 * 1024;
    private static final long SPEED_WALL_MS = 2000L;
    private static final long SPEED_READ_TIMEOUT_S = 2L;
    public static final int SPEED_FAST_KBPS = 800;
    public static final int SPEED_MID_KBPS = 200;

    private static volatile OkHttpClient client;
    private static volatile OkHttpClient speedClient;

    private HealthProbe() {
    }

    /**
     * 探测结果：{@code verdict} 1=可用 / -1=确凿失败 / 0=未验证（默认），
     * 附带证据标记与异常细分标记（{@code dnsError}/{@code sslError}/{@code timeout}/
     * {@code ioError}），供上层判定是否快速重试 1 次。
     */
    public static final class ProbeResult {
        public int verdict = UNVERIFIED;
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
        /** v3.1.40：异常细分（供重试判定）。 */
        public boolean dnsError;
        public boolean sslError;
        public boolean timeout;
    }

    /** v3.1.40：测速结果（只存内存、仅用于展示速度档，不落盘）。 */
    public static final class SpeedResult {
        /** 估算速度（KB/s），0 表示未测到数据。 */
        public int speedKBps;
        /** 速度档：{@link SourceHealth#TIER_NONE} / {@code TIER_SLOW} / {@code TIER_MID} / {@code TIER_FAST}。 */
        public int tier = SourceHealth.TIER_NONE;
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
        /** v3.1.40：异常细分与可展示原因。 */
        boolean dnsError;
        boolean sslError;
        boolean timeout;
        String errorReason = "";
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
            r.dnsError = get.dnsError;
            r.sslError = get.sslError;
            r.timeout = get.timeout;
            r.reason = TextUtils.isEmpty(get.errorReason) ? "连接失败" : get.errorReason;
            return r;
        }
        // S1：读超时/连接重置 → 未验证（保留明确原因「读取超时」，绝不当「body 为空」判死）
        if (get.readError) {
            r.readError = true;
            r.timeout = true;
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
        // HP-4：416（Range 不被接受）不再当「内容为空」判死，一律 UNVERIFIED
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
            // HP-1：HTML 伪装（即使正文里塞了 #EXTM3U）判确凿失败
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
            classifyError(g, th);
        } finally {
            close(resp);
        }
        return g;
    }

    /** v3.1.40：连接阶段异常细分（DNS / SSL / 超时 / 其它 IO）。 */
    private static void classifyError(Get g, Throwable th) {
        Throwable c = th;
        if (c instanceof java.net.UnknownHostException) {
            g.dnsError = true;
            g.errorReason = "DNS 解析失败";
        } else if (c instanceof javax.net.ssl.SSLException) {
            g.sslError = true;
            g.errorReason = "SSL 失败";
        } else if (c instanceof java.net.SocketTimeoutException) {
            g.timeout = true;
            g.errorReason = "连接超时";
        } else if (c instanceof java.io.IOException) {
            g.errorReason = "连接失败";
        } else {
            g.errorReason = "连接失败";
        }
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
        client = buildClient(false);
        return client;
    }

    private static synchronized OkHttpClient speedClient() {
        if (speedClient != null) return speedClient;
        speedClient = buildClient(true);
        return speedClient;
    }

    /**
     * v3.1.40：探测 client 与播放器同口径派生 —— 基座取 {@code OkGoHelper.getItvClient()}
     * （同 DNS/hosts/SSL/代理/重定向），为空回退 catvod {@code OkHttp.client()}；
     * 探测 client 连接 10s / 读 12s / 写 12s，测速 client 连接 5s / 读 2s。
     */
    private static OkHttpClient buildClient(boolean forSpeed) {
        OkHttpClient base = null;
        try {
            base = com.github.tvbox.osc.util.OkGoHelper.getItvClient();
        } catch (Throwable ignored) {
        }
        if (base == null) {
            try {
                base = com.github.catvod.net.OkHttp.client();
            } catch (Throwable ignored) {
            }
        }
        OkHttpClient.Builder b = base == null ? new OkHttpClient.Builder() : base.newBuilder();
        try {
            b.dns(com.github.tvbox.osc.util.OkGoHelper.playerDns());
        } catch (Throwable ignored) {
        }
        if (forSpeed) {
            b.connectTimeout(SPEED_CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
                    .readTimeout(SPEED_READ_TIMEOUT_S, TimeUnit.SECONDS)
                    .writeTimeout(SPEED_READ_TIMEOUT_S, TimeUnit.SECONDS);
        } else {
            b.connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
                    .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
                    .writeTimeout(WRITE_TIMEOUT_S, TimeUnit.SECONDS);
        }
        b.retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(true);
        return b.build();
    }

    // ---------------- v3.1.40 测速 ----------------

    /**
     * 直链测速：最多读 512KB、墙钟 2s 截止即 close；m3u8 先取播放列表（主清单 → 子清单，
     * 最多两层）定位首个分片再测速。
     *
     * <p>阈值：快 ≥ {@link #SPEED_FAST_KBPS} KB/s、中 ≥ {@link #SPEED_MID_KBPS} KB/s、慢 &lt; 200 KB/s；
     * 异常/未读到任何数据返回 {@code tier = 0}（不影响可用性判定）。</p>
     */
    public static SpeedResult speedProbe(String url, HashMap<String, String> header, boolean m3u8) {
        SpeedResult result = new SpeedResult();
        String target = url == null ? "" : url.trim();
        if (!isHttp(target)) return result;
        // v3.1.40 S2：m3u8 可能两层（主清单 → 子清单 → 分片），最多递归两层再测速
        boolean playlist = m3u8 || isM3u8Url(target);
        for (int depth = 0; playlist && depth < 2; depth++) {
            String next = firstPlaylistUri(target, header);
            if (TextUtils.isEmpty(next) || !isHttp(next)) return result;
            target = next;
            playlist = isM3u8Url(target);
        }
        if (playlist) return result; // 两层仍是清单，无法定位分片：不测速（tier = NONE）
        return measure(target, header);
    }

    /** 取 m3u8 首个非注释 URI（主子清单=子清单地址、媒体清单=首个分片），相对路径按清单地址解析。 */
    private static String firstPlaylistUri(String playlistUrl, HashMap<String, String> header) {
        Get g = get(playlistUrl, header, M3U8_BYTES);
        if (g.ioError || g.readError || (g.code != 200 && g.code != 206)) return "";
        String text = g.text();
        if (TextUtils.isEmpty(text)) return "";
        String base = TextUtils.isEmpty(g.finalUrl) ? playlistUrl : g.finalUrl;
        for (String line : text.split("\r?\n")) {
            String t = line == null ? "" : line.trim();
            if (t.isEmpty() || t.charAt(0) == '#') continue;
            return resolveUrl(base, t);
        }
        return "";
    }

    private static String resolveUrl(String base, String ref) {
        try {
            okhttp3.HttpUrl b = okhttp3.HttpUrl.parse(base);
            if (b != null) {
                okhttp3.HttpUrl r = b.resolve(ref);
                if (r != null) return r.toString();
            }
        } catch (Throwable ignored) {
        }
        return isHttp(ref) ? ref : "";
    }

    private static SpeedResult measure(String url, HashMap<String, String> header) {
        SpeedResult r = new SpeedResult();
        Response resp = null;
        InputStream in = null;
        long begin = android.os.SystemClock.elapsedRealtime();
        int total = 0;
        try {
            Request.Builder rb = new Request.Builder().url(url).get();
            applyHeaders(rb, header);
            rb.header("Range", "bytes=0-" + (SPEED_BYTES - 1));
            resp = speedClient().newCall(rb.build()).execute();
            if (resp.code() != 200 && resp.code() != 206) return r;
            ResponseBody body = resp.body();
            if (body == null) return r;
            in = body.byteStream();
            byte[] buf = new byte[16 * 1024];
            while (total < SPEED_BYTES) {
                if (android.os.SystemClock.elapsedRealtime() - begin >= SPEED_WALL_MS) {
                    // 墙钟截止：直接用已读字节算速度（一个字节都没读到时按未测到处理）
                    break;
                }
                int want = Math.min(buf.length, SPEED_BYTES - total);
                int n = in.read(buf, 0, want);
                if (n <= 0) break;
                total += n;
            }
        } catch (Throwable th) {
            // 读超时/中断：用已读到的字节算速度；一个字节都没读到则视为测速失败（tier 0）
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
            close(resp);
        }
        long used = android.os.SystemClock.elapsedRealtime() - begin;
        if (used < 1L) used = 1L;
        if (total <= 0) {
            // v3.1.40 S3：一个字节都没读到 → 无速度档（不再报「慢 + 0KB/s」的矛盾组合）
            r.speedKBps = 0;
            r.tier = SourceHealth.TIER_NONE;
            return r;
        }
        int kbps = (int) ((long) total * 1000L / 1024L / used);
        r.speedKBps = Math.max(0, kbps);
        if (r.speedKBps >= SPEED_FAST_KBPS) r.tier = SourceHealth.TIER_FAST;
        else if (r.speedKBps >= SPEED_MID_KBPS) r.tier = SourceHealth.TIER_MID;
        else r.tier = SourceHealth.TIER_SLOW;
        return r;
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
