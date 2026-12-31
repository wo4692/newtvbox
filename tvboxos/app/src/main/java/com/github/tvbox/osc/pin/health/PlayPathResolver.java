package com.github.tvbox.osc.pin.health;

import android.text.TextUtils;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.pin.match.ChannelEntry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.concurrent.TimeoutException;

/**
 * v3.1.32 复用「真实播放链路」取 url + header：
 * {@code detailContent → 首个 flag 首集 → playerContent → url/parse/jx/playUrl/header}。
 *
 * <p>与 {@code PlayFragment} 保持同一口径：{@code header}/{@code headers} 两个字段都读、
 * {@code parse} 缺省为 "1"、{@code jx} 缺省为 "0"、{@code url} 为 JSON 数组时取首个 http(s) 项、
 * {@code msg} 非空即视为解析失败。</p>
 *
 * <p><b>不误杀</b>：只把「连续 2 次空/msg」判不可用；超时/异常一律 UNKNOWN。</p>
 */
public final class PlayPathResolver {

    static final long DETAIL_TIMEOUT_MS = 12000L;
    static final long PLAY_MIN_TIMEOUT_MS = 10000L;
    static final long PLAY_MAX_TIMEOUT_MS = 24000L;
    private static final long RETRY_GAP_MS = 800L;
    /** 连续 N+1 次空/msg 才判不可用（规则表：连续 2 次）。 */
    private static final int MAX_EMPTY_RETRY = 1;

    private PlayPathResolver() {
    }

    /** 两段真实 spider/接口调用，由 {@link SourceHealthTester} 用 SourceViewModel 的 health 旁路实现。 */
    public interface Channel {
        AbsXml detail(String sourceKey, String vodId, long timeoutMs) throws Exception;

        JSONObject play(String sourceKey, String flag, String url, long timeoutMs) throws Exception;
    }

    /** 解析结论：{@code state} 已定（OK/FAILED/UNKNOWN）或 {@code needProbe=true} 待直链探测。 */
    public static final class Resolved {
        public int state = SourceHealth.UNKNOWN;
        public String reason = "";
        /** direct / parse / cloud。 */
        public String playKind = "";
        public boolean needProbe;
        public String url = "";
        public HashMap<String, String> header = new HashMap<String, String>();
        public boolean m3u8;
        public String flag = "";
        public String episode = "";
        /** 探测结果缓存键（sourceKey|vodId|flag|episode|v1）。 */
        public String cacheKey = "";
    }

    private static final class Pick {
        String flag = "";
        String episode = "";
        String url = "";
    }

    private static final class Parsed {
        String url = "";
        String playUrl = "";
        String msg = "";
        boolean parse = true;
        boolean jx;
        boolean failed;
        HashMap<String, String> header = new HashMap<String, String>();

        String reason() {
            if (TextUtils.isEmpty(msg)) return "解析失败";
            String m = msg.length() > 14 ? msg.substring(0, 14) : msg;
            return "解析失败：" + m;
        }

        static Parsed of(JSONObject info) {
            Parsed p = new Parsed();
            if (info == null) {
                p.failed = true;
                return p;
            }
            p.msg = safe(info.optString("msg", "")).trim();
            p.playUrl = safe(info.optString("playUrl", "")).trim();
            p.url = extractUrl(info.opt("url"));
            String parseRaw = safe(info.optString("parse", "1")).trim();
            p.parse = "1".equals(parseRaw) || "true".equalsIgnoreCase(parseRaw);
            String jxRaw = safe(info.optString("jx", "0")).trim();
            p.jx = "1".equals(jxRaw) || "true".equalsIgnoreCase(jxRaw);
            appendHeaders(p.header, info.opt("header"));
            appendHeaders(p.header, info.opt("headers"));
            p.failed = !p.msg.isEmpty() || (p.url.isEmpty() && p.playUrl.isEmpty());
            return p;
        }
    }

    /**
     * 走一遍「detail → play」解析链路。
     *
     * <p>超时/异常 → UNKNOWN；连续 2 次空/msg → FAILED；parse 型直接给出结论；
     * 直链/云盘 → {@code needProbe=true}，由调用方探测直链。</p>
     */
    public static Resolved resolve(Channel ch, ChannelEntry entry) {
        Resolved out = new Resolved();
        if (entry == null) {
            out.reason = "缺少片源";
            return out;
        }
        boolean cloud = isCloud(entry);
        out.playKind = cloud ? "cloud" : "direct";
        if (ch == null) {
            out.reason = "缺少执行器";
            return out;
        }

        // ---------- 1) detailContent：取首个 flag 首集 ----------
        Pick pick = null;
        String lastMsg = "";
        for (int attempt = 0; attempt <= MAX_EMPTY_RETRY; attempt++) {
            if (attempt > 0) sleep(RETRY_GAP_MS);
            AbsXml data;
            try {
                data = ch.detail(entry.sourceKey, entry.vodId, DETAIL_TIMEOUT_MS);
            } catch (TimeoutException te) {
                out.state = SourceHealth.UNKNOWN;
                out.reason = "详情超时";
                return out;
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                out.state = SourceHealth.UNKNOWN;
                out.reason = "已取消";
                return out;
            } catch (java.io.IOException ioe) {
                // S2：内层明确回报 IO 失败 → 不确定，不计入「连续 2 次空」
                out.state = SourceHealth.UNKNOWN;
                out.reason = "详情读取失败";
                return out;
            } catch (Throwable th) {
                out.state = SourceHealth.UNKNOWN;
                out.reason = "详情异常";
                return out;
            }
            if (data != null && !TextUtils.isEmpty(data.msg)) {
                String m = data.msg.trim();
                lastMsg = m.length() > 8 ? m.substring(0, 8) : m;
            }
            pick = pick(data);
            if (pick != null) break;
        }
        if (pick == null) {
            out.state = SourceHealth.FAILED;
            out.reason = TextUtils.isEmpty(lastMsg) ? "未取到播放地址" : ("未取到播放地址：" + lastMsg);
            return out;
        }
        out.flag = pick.flag;
        out.episode = pick.episode;
        out.cacheKey = SourceHealthTester.key(entry.sourceKey, entry.vodId, pick.flag, pick.episode);

        // ---------- 2) playerContent ----------
        Parsed parsed = null;
        for (int attempt = 0; attempt <= MAX_EMPTY_RETRY; attempt++) {
            if (attempt > 0) sleep(RETRY_GAP_MS);
            JSONObject info;
            try {
                info = ch.play(entry.sourceKey, pick.flag, pick.url, playTimeoutMs(entry.sourceKey));
            } catch (TimeoutException te) {
                out.state = SourceHealth.UNKNOWN;
                out.reason = "解析超时";
                return out;
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                out.state = SourceHealth.UNKNOWN;
                out.reason = "已取消";
                return out;
            } catch (java.io.IOException ioe) {
                // S2：内层明确回报 IO 失败 → 不确定，不计入「连续 2 次空」
                out.state = SourceHealth.UNKNOWN;
                out.reason = "解析读取失败";
                return out;
            } catch (Throwable th) {
                out.state = SourceHealth.UNKNOWN;
                out.reason = "解析异常";
                return out;
            }
            parsed = Parsed.of(info);
            if (!parsed.failed) break;
        }
        if (parsed == null || parsed.failed) {
            out.state = SourceHealth.FAILED;
            out.reason = parsed == null ? "解析失败" : parsed.reason();
            return out;
        }
        out.url = parsed.url;
        out.header = parsed.header;
        out.m3u8 = HealthProbe.isM3u8Url(parsed.url);

        if (parsed.parse || parsed.jx || !TextUtils.isEmpty(parsed.playUrl)) {
            // parse 型（parse=1 / jx=1 / playUrl 非空）：返回合法 http(s) url 即解析链路可用
            out.playKind = cloud ? "cloud" : "parse";
            if (HealthProbe.isHttp(parsed.url) || HealthProbe.isHttp(parsed.playUrl)) {
                out.state = SourceHealth.OK;
                out.reason = "";
            } else {
                out.state = SourceHealth.UNKNOWN;
                out.reason = "解析结果无效";
            }
            return out;
        }
        if (!HealthProbe.isHttp(parsed.url)) {
            // S3：magnet:/ed2k:/thunder:///proxy:///data: 等非 http 协议不是「不可用」，
            // 这类源不走直链探测，一律保留展示（UNKNOWN），避免整批被折叠
            out.state = SourceHealth.UNKNOWN;
            out.reason = "非直链协议";
            return out;
        }
        out.state = SourceHealth.UNKNOWN;
        out.reason = "";
        out.needProbe = true;
        return out;
    }

    // ---------------- detail 解析 ----------------

    private static Pick pick(AbsXml data) {
        if (data == null || data.movie == null || data.movie.videoList == null
                || data.movie.videoList.isEmpty()) return null;
        for (Movie.Video video : data.movie.videoList) {
            if (video == null || video.urlBean == null || video.urlBean.infoList == null) continue;
            for (Movie.Video.UrlBean.UrlInfo info : video.urlBean.infoList) {
                if (info == null || TextUtils.isEmpty(info.flag)) continue;
                if (info.beanList == null || info.beanList.isEmpty()) continue;
                for (Movie.Video.UrlBean.UrlInfo.InfoBean bean : info.beanList) {
                    if (bean == null || TextUtils.isEmpty(bean.url)) continue;
                    Pick p = new Pick();
                    p.flag = info.flag;
                    p.episode = bean.name == null ? "" : bean.name;
                    p.url = bean.url;
                    return p;
                }
            }
        }
        return null;
    }

    // ---------------- url / header 解析（与 PlayFragment 同口径） ----------------

    private static String extractUrl(Object raw) {
        if (raw == null || raw == JSONObject.NULL) return "";
        if (raw instanceof JSONArray) return firstHttpFromArray((JSONArray) raw);
        String text = String.valueOf(raw).trim();
        if (text.startsWith("[")) {
            try {
                return firstHttpFromArray(new JSONArray(text));
            } catch (Throwable th) {
                return firstHttpInText(text);
            }
        }
        return text;
    }

    private static String firstHttpFromArray(JSONArray array) {
        if (array == null) return "";
        for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            if (item == null || item == JSONObject.NULL) continue;
            String http = firstHttpInText(String.valueOf(item));
            if (!http.isEmpty()) return http;
        }
        return "";
    }

    /** 从「片名$http://...」这类串里截出首个 http(s) 地址（与 firstUrlByArray 等价但更宽松）。 */
    private static String firstHttpInText(String text) {
        if (TextUtils.isEmpty(text)) return "";
        int plain = text.indexOf("http://");
        int secure = text.indexOf("https://");
        int at;
        if (plain < 0) at = secure;
        else if (secure < 0) at = plain;
        else at = Math.min(plain, secure);
        if (at < 0) return "";
        return text.substring(at).trim();
    }

    private static void appendHeaders(HashMap<String, String> headers, Object rawHeaders) {
        if (rawHeaders == null || rawHeaders == JSONObject.NULL) return;
        try {
            JSONObject json = null;
            if (rawHeaders instanceof JSONObject) {
                json = (JSONObject) rawHeaders;
            } else if (rawHeaders instanceof String) {
                String text = ((String) rawHeaders).trim();
                if (!TextUtils.isEmpty(text)) json = new JSONObject(text);
            }
            if (json == null) return;
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (!TextUtils.isEmpty(key)) headers.put(key, safe(json.optString(key, "")));
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 其它 ----------------

    /**
     * 云盘 spider 识别（M6：收敛到明确标识，避免裸子串误判）。
     *
     * <p>旧实现用 {@code key.contains("pan")} 会命中 panda / company / japan 等源名或 key；
     * 现在只用两类证据：① badge / 源名含「云盘」；② sourceKey 命中云盘 token 白名单
     * （quark / aliyun / alipan / baidu / 115 / pikpak / uc / cloud / pan. 等边界形式）。</p>
     */
    static boolean isCloud(ChannelEntry entry) {
        if (entry == null) return false;
        String badge = safe(entry.badge);
        String name = safe(entry.sourceName);
        if (badge.contains("云盘") || name.contains("云盘")) return true;
        String key = safe(entry.sourceKey).toLowerCase(java.util.Locale.ROOT);
        if (key.isEmpty()) return false;
        String[] tokens = {"quark", "aliyun", "alipan", "ali.yun", "baidu", "115", "pikpak", "ucpan",
                "uc_", "_uc", "cloud", "pan.", ".pan", "pan_", "_pan", "drive"};
        for (String token : tokens) {
            if (key.contains(token)) return true;
        }
        return false;
    }

    static long playTimeoutMs(String sourceKey) {
        long seconds = 15L;
        try {
            SourceBean bean = ApiConfig.get().getSource(sourceKey);
            if (bean != null) seconds = bean.getPlayTimeoutSeconds();
        } catch (Throwable ignored) {
        }
        long ms = seconds * 1000L;
        if (ms < PLAY_MIN_TIMEOUT_MS) ms = PLAY_MIN_TIMEOUT_MS;
        if (ms > PLAY_MAX_TIMEOUT_MS) ms = PLAY_MAX_TIMEOUT_MS;
        return ms;
    }

    private static void sleep(long ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
