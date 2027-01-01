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
 * {@code parse} 缺省为 "1"、{@code jx} 缺省为 "0"、{@code url} 为 JSON 数组时取首个 http(s) 项；
 * <b>v3.1.42：msg 不再非空即判死</b>——有可用 url/playUrl 或临时态文案时把 msg 作为 note 透传。</p>
 *
 * <p>v3.1.42 三态：{@link SourceHealth#OK} / {@link SourceHealth#FAILED}（仅确凿失败：
 * 明确失效/容量 msg 或 DetailCheck strong）/ {@link SourceHealth#UNVERIFIED}（未验证，含超时/
 * IO/空列表/私有协议/临时态，保留可见、排末尾、不缓存）；云盘永不做直链探测；
 * 被取消（InterruptedException）返回 null 不入库。</p>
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
        /** v3.1.42：soft 提示文案 —— 不判 FAILED、不隐藏，只作右栏提示。 */
        public String detailSoft = "";
        /** v3.1.42：解析 msg 的临时态透传提示（如「解析中/转存中」），仅作右栏提示。 */
        public String note = "";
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
        /** 非致命 msg 透传（如「解析中/转存中」），仅作右栏提示。 */
        String note = "";
        boolean parse = true;
        boolean jx;
        boolean failed;
        HashMap<String, String> header = new HashMap<String, String>();

        String reason() {
            if (TextUtils.isEmpty(msg)) return "解析失败";
            return trunc(msg, 20);
        }

        /** 临时态文案：解析中/转存中/二次跳转等，一律不判死。 */
        private static boolean isTemporaryMsg(String msg) {
            if (TextUtils.isEmpty(msg)) return false;
            String m = msg.toLowerCase(java.util.Locale.ROOT);
            return m.contains("解析中") || m.contains("稍后") || m.contains("转存中")
                    || m.contains("正在转存") || m.contains("等待") || m.contains("二次跳转")
                    || m.contains("处理中") || m.contains("请稍候") || m.contains("生成中")
                    || m.contains("获取中") || m.contains("排队") || m.contains("loading")
                    || m.contains("pending") || m.contains("wait");
        }

        /** 确凿失败文案：仅容量不足/空间不足/失效/过期/超限等明确失败时计 FAILED。 */
        private static boolean isDefiniteFailMsg(String msg) {
            if (TextUtils.isEmpty(msg)) return false;
            return msg.contains("容量不足") || msg.contains("容量已满") || msg.contains("空间不足")
                    || msg.contains("空间不够") || msg.contains("超限") || msg.contains("失效")
                    || msg.contains("过期") || msg.contains("配额") || msg.contains("已取消")
                    || msg.contains("不存在") || msg.contains("已删除") || msg.contains("解析失败")
                    || msg.contains("获取失败") || msg.contains("转存失败") || msg.contains("无权限")
                    || msg.contains("无法访问");
        }

        private static String trunc(String s, int max) {
            if (s == null) return "";
            return s.length() > max ? s.substring(0, max) : s;
        }

        static Parsed of(JSONObject info) {
            Parsed p = new Parsed();
            if (info == null) return p; // null 无证据 → UNVERIFIED，不判死
            p.msg = safe(info.optString("msg", "")).trim();
            p.playUrl = safe(info.optString("playUrl", "")).trim();
            p.url = extractUrl(info.opt("url"));
            String parseRaw = safe(info.optString("parse", "1")).trim();
            p.parse = "1".equals(parseRaw) || "true".equalsIgnoreCase(parseRaw);
            String jxRaw = safe(info.optString("jx", "0")).trim();
            p.jx = "1".equals(jxRaw) || "true".equalsIgnoreCase(jxRaw);
            appendHeaders(p.header, info.opt("header"));
            appendHeaders(p.header, info.opt("headers"));
            boolean hasUrl = !p.url.isEmpty() || !p.playUrl.isEmpty();
            boolean definite = isDefiniteFailMsg(p.msg);
            boolean temp = !definite && isTemporaryMsg(p.msg);
            // v3.1.42：msg 非空但已拿到 url/playUrl，或属临时态 → 不判死，msg 转 note 提示
            if (hasUrl || temp) {
                p.note = trunc(p.msg, 20);
            } else {
                // 仅既无可用 url/playUrl 且 msg 明确表示确定失败才判 FAILED
                p.failed = definite;
            }
            return p;
        }
    }

    /** 未验证结论：保留原因、下沉末尾、不缓存、不隐藏，交用户点击试播。 */
    private static void unverified(Resolved out, String reason) {
        out.state = SourceHealth.UNVERIFIED;
        out.reason = reason == null || reason.isEmpty() ? "未验证" : reason;
    }

    /**
     * 走一遍「detail → play」解析链路（v3.1.42：OK / 确凿 FAILED / UNVERIFIED，或 needProbe）。
     *
     * <p>首源详情先做 {@link DetailCheck} 身份二次校验：仅 strong（≥2 项矛盾）记 FAILED；
     * soft 写进 {@link Resolved#detailSoft} 供右栏提示；云盘永不做直链探测；
     * 被取消（InterruptedException）返回 null（调用方不得入库）。</p>
     */
    public static Resolved resolve(Channel ch, ChannelEntry entry) {
        Resolved out = new Resolved();
        if (entry == null) {
            unverified(out, "缺少片源");
            return out;
        }
        boolean cloud = isCloud(entry);
        out.playKind = cloud ? "cloud" : "direct";
        if (ch == null) {
            unverified(out, "缺少执行器");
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
                unverified(out, "详情超时");
                return out;
            } catch (java.io.IOException ioe) {
                unverified(out, "详情读取失败");
                return out;
            } catch (Throwable th) {
                unverified(out, "详情解析失败");
                return out;
            }
            if (data != null && !TextUtils.isEmpty(data.msg)) {
                String m = data.msg.trim();
                lastMsg = m.length() > 8 ? m.substring(0, 8) : m;
            }
            // v3.1.42：仅 strong（≥2 项矛盾）判确凿失败；soft（单项）只写 Note 提示，继续解析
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
            // 连续 2 次空 videoList：证据不足，不判死
            unverified(out, TextUtils.isEmpty(lastMsg) ? "未取到播放地址" : ("未取到播放地址：" + lastMsg));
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
                unverified(out, "解析超时");
                return out;
            } catch (java.io.IOException ioe) {
                unverified(out, "解析读取失败");
                return out;
            } catch (Throwable th) {
                unverified(out, "解析异常");
                return out;
            }
            parsed = Parsed.of(info);
            if (!parsed.failed) break;
        }
        if (parsed == null || parsed.failed) {
            if (parsed != null && parsed.failed) {
                out.state = SourceHealth.FAILED; // 明确容量/失效/过期 msg
                out.reason = parsed.reason();
            } else {
                unverified(out, parsed == null ? "解析失败" : "未取到播放地址");
            }
            return out;
        }
        out.url = parsed.url;
        out.header = parsed.header;
        out.note = parsed.note;
        out.m3u8 = HealthProbe.isM3u8Url(parsed.url);

        boolean parseLike = parsed.parse || parsed.jx || !TextUtils.isEmpty(parsed.playUrl);

        if (cloud) {
            // v3.1.42：云盘永不探测；非 http（私有协议/二次跳转中间态）不判死，交用户点击试播
            out.playKind = "cloud";
            if (HealthProbe.isHttp(parsed.url) || HealthProbe.isHttp(parsed.playUrl)) {
                out.state = SourceHealth.OK;
                out.reason = "";
            } else {
                unverified(out, "未验证（云盘私有协议）");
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
                unverified(out, "解析结果未验证");
            }
            return out;
        }
        if (!HealthProbe.isHttp(parsed.url)) {
            // 非 http（magnet:/ed2k:/thunder:///proxy:///data:）不探测、不判死，交播放器
            out.playKind = "direct";
            unverified(out, "未验证（非直链协议）");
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
