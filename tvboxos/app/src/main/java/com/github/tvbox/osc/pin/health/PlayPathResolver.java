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
 * <p>v3.1.40 二态改造：只产出 {@link SourceHealth#OK} / {@link SourceHealth#FAILED}（或
 * {@code needProbe=true} 交直链探测）；首源详情先做 {@link DetailCheck} 身份二次校验；
 * 云盘永不做直链探测；被取消（InterruptedException）返回 null 不入库。</p>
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

    /** 解析结论：{@code state} 已定（OK/FAILED）或 {@code needProbe=true} 待直链探测。 */
    public static final class Resolved {
        public int state = SourceHealth.PENDING;
        public String reason = "";
        /** direct / parse / cloud。 */
        public String playKind = "";
        public boolean needProbe;
        public String url = "";
        public HashMap<String, String> header = new HashMap<String, String>();
        public boolean m3u8;
        public String flag = "";
        public String episode = "";
        /** 探测结果缓存键（sourceKey|vodId|flag|episode|v2）。 */
        public String cacheKey = "";
        /** v3.1.40：详情二次校验命中的原因（空串 = 未判不符）。 */
        public String detailMismatch = "";
        /** v3.1.40 X1：soft 级（仅单项片名不符）提示文案 —— 不判 FAILED、不折叠，只作右栏提示。 */
        public String detailSoft = "";
        /** v3.1.40：测速结论回填位（由 SourceHealthTester 填充）。 */
        public int speedKBps;
        public int speedTier = SourceHealth.TIER_NONE;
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
            // v3.1.40：云盘容量/空间/失效/过期类文案是用户最关心的失败原因，原样保留（截断防溢出）
            if (isCapacityMsg(msg)) {
                return msg.length() > 20 ? msg.substring(0, 20) : msg;
            }
            String m = msg.length() > 14 ? msg.substring(0, 14) : msg;
            return "解析失败：" + m;
        }

        private static boolean isCapacityMsg(String msg) {
            if (TextUtils.isEmpty(msg)) return false;
            return msg.contains("容量") || msg.contains("空间不足") || msg.contains("超限")
                    || msg.contains("失效") || msg.contains("过期") || msg.contains("配额")
                    || msg.contains("已取消") || msg.contains("不存在");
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
     * 走一遍「detail → play」解析链路（v3.1.40 二态：只产出 OK / FAILED，或 needProbe 交直链探测）。
     *
     * <p>首源详情先做 {@link DetailCheck} 身份二次校验：strong 判不可用；
     * soft（仅单项片名不符）不判死、只把原因写进 {@link Resolved#detailSoft} 供右栏提示；
     * 云盘永不置 {@code needProbe}；被取消（InterruptedException）返回 null（调用方不得入库）。</p>
     */
    public static Resolved resolve(Channel ch, ChannelEntry entry) {
        Resolved out = new Resolved();
        if (entry == null) {
            out.state = SourceHealth.FAILED;
            out.reason = "缺少片源";
            return out;
        }
        boolean cloud = isCloud(entry);
        out.playKind = cloud ? "cloud" : "direct";
        if (ch == null) {
            out.state = SourceHealth.FAILED;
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
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            } catch (TimeoutException te) {
                out.state = SourceHealth.FAILED;
                out.reason = "详情超时";
                return out;
            } catch (java.io.IOException ioe) {
                out.state = SourceHealth.FAILED;
                out.reason = "详情读取失败";
                return out;
            } catch (Throwable th) {
                out.state = SourceHealth.FAILED;
                out.reason = "详情解析失败";
                return out;
            }
            if (data != null && !TextUtils.isEmpty(data.msg)) {
                String m = data.msg.trim();
                lastMsg = m.length() > 8 ? m.substring(0, 8) : m;
            }
            // v3.1.40 X1：首源详情二次校验 —— strong 判不可用；soft（仅单项片名不符）
            // 不判死、不折叠，只把原因带回右栏提示（Note 展示），继续走正常解析链路
            DetailCheck.Mismatch mm = firstMismatch(data, entry);
            if (mm != null) {
                if (mm.strong) {
                    out.state = SourceHealth.FAILED;
                    out.detailMismatch = mm.reason;
                    out.reason = mm.reason;
                    return out;
                }
                if (TextUtils.isEmpty(out.detailSoft)) out.detailSoft = mm.reason;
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
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            } catch (TimeoutException te) {
                out.state = SourceHealth.FAILED;
                out.reason = "解析超时";
                return out;
            } catch (java.io.IOException ioe) {
                out.state = SourceHealth.FAILED;
                out.reason = "解析读取失败";
                return out;
            } catch (Throwable th) {
                out.state = SourceHealth.FAILED;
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

        boolean parseLike = parsed.parse || parsed.jx || !TextUtils.isEmpty(parsed.playUrl);

        if (cloud) {
            // v3.1.40：云盘永不置 needProbe —— 解析链路拿到合法 http 地址即判可用，非 http 协议判不可用
            out.playKind = "cloud";
            if (HealthProbe.isHttp(parsed.url) || HealthProbe.isHttp(parsed.playUrl)) {
                out.state = SourceHealth.OK;
                out.reason = "";
            } else {
                out.state = SourceHealth.FAILED;
                out.reason = "非直链协议";
            }
            return out;
        }
        if (parseLike) {
            // parse 型（parse=1 / jx=1 / playUrl 非空）：返回合法 http(s) url 即解析链路可用
            out.playKind = "parse";
            if (HealthProbe.isHttp(parsed.url) || HealthProbe.isHttp(parsed.playUrl)) {
                out.state = SourceHealth.OK;
                out.reason = "";
            } else {
                out.state = SourceHealth.FAILED;
                out.reason = "解析结果无效";
            }
            return out;
        }
        if (!HealthProbe.isHttp(parsed.url)) {
            // 非 http 协议（magnet:/ed2k:/thunder:///proxy:///data:）不走直链探测，直接判不可用
            out.playKind = "direct";
            out.state = SourceHealth.FAILED;
            out.reason = "非直链协议";
            return out;
        }
        out.playKind = "direct";
        out.state = SourceHealth.PENDING;
        out.reason = "";
        out.needProbe = true;
        return out;
    }

    /** 取 detail 首个条目与作品身份做二次校验；无数据/无身份字段返回 null（不判死）。 */
    private static DetailCheck.Mismatch firstMismatch(AbsXml data, ChannelEntry entry) {
        if (entry == null || data == null || data.movie == null
                || data.movie.videoList == null || data.movie.videoList.isEmpty()) {
            return null;
        }
        Movie.Video first = data.movie.videoList.get(0);
        if (first == null) return null;
        return DetailCheck.check(first, entry.workTitle, entry.workYear, entry.workType, entry.workSeason);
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
    public static boolean isCloud(ChannelEntry entry) {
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
