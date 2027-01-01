package com.github.tvbox.osc.pin.health;

/**
 * v3.1.32 片源健康检测结果模型。
 *
 * <p><b>仅内存</b>：本对象只在 {@link SourceHealthStore}（LRU + TTL 进程内缓存）与
 * {@link com.github.tvbox.osc.pin.match.ChannelEntry} 的 transient 字段中流转，
 * <b>不写入</b> {@code PinBindingStore}、不落盘、不含任何可复用的播放 URL。</p>
 *
 * <p>v3.1.42 三态语义（<b>均不控制条目可见性</b>，只用于排序与原因提示）：
 * {@code PENDING} 未开始 / {@code TESTING} 检测中 / {@code OK} 可用 /
 * {@code FAILED} 确凿死链（404/410、空 body、非视频 HTML/JSON、失效文本、非有效 m3u8、DetailCheck strong）/
 * {@code UNVERIFIED} 未验证（超时、鉴权、5xx、DNS/SSL/IO、msg 临时态、私有协议等）。
 * {@code UNKNOWN} 仅保留常量兼容旧引用。</p>
 */
public final class SourceHealth {

    public static final int PENDING = 0;
    public static final int TESTING = 1;
    public static final int OK = 2;
    /** 确凿死链：仅用于排序最末 + 短时缓存（5s），仍保持可见可点播。 */
    public static final int FAILED = 3;
    /** @deprecated v3.1.40 起二态判定，任何路径不再产出/缓存该状态。 */
    @Deprecated
    public static final int UNKNOWN = 4;
    /** v3.1.42：未验证（证据不足，不判死、不缓存、不隐藏，仅下沉并提示原因）。 */
    public static final int UNVERIFIED = 5;

    /** v3.1.40：测速档位（0 无 / 1 慢 / 2 中 / 3 快）。 */
    public static final int TIER_NONE = 0;
    public static final int TIER_SLOW = 1;
    public static final int TIER_MID = 2;
    public static final int TIER_FAST = 3;

    public int state = PENDING;
    /** 展示用短原因（如「地址不存在(404)」）；OK/TESTING 为空串，避免污染条目注脚。 */
    public String reason = "";
    /** direct / parse / cloud。 */
    public String playKind = "";
    /** 所属条目 key（sourceKey|vodId）。 */
    public String key = "";
    public long testedAt;
    public int latencyMs;
    /** v3.1.40：直链测速估算速度（KB/s，仅内存展示用）。 */
    public int speedKBps;
    /** v3.1.40：测速档位（{@link #TIER_*}）。 */
    public int speedTier = TIER_NONE;
    /**
     * v3.1.40 X1：详情二次校验 soft 级提示（单项矛盾）。
     * 仅作右栏 Note 展示，<b>不影响</b>健康状态与速度档；纯内存字段。
     */
    public String detailSoft = "";
    /** v3.1.42：解析链路临时态提示（如「解析中/转存中」），仅作右栏 Note 展示；纯内存字段。 */
    public String noteHint = "";

    public static SourceHealth of(int state, String reason, String playKind, int latencyMs) {
        SourceHealth h = new SourceHealth();
        h.state = state;
        h.reason = reason == null ? "" : reason;
        h.playKind = playKind == null ? "" : playKind;
        h.latencyMs = Math.max(0, latencyMs);
        h.testedAt = System.currentTimeMillis();
        return h;
    }

    public static SourceHealth ok(String playKind, int latencyMs) {
        return ok(playKind, latencyMs, 0, TIER_NONE);
    }

    /** v3.1.40：带测速结论的可用结果（直链测速成功时使用）。 */
    public static SourceHealth ok(String playKind, int latencyMs, int speedKBps, int speedTier) {
        SourceHealth h = of(OK, "", playKind, latencyMs);
        h.speedKBps = Math.max(0, speedKBps);
        h.speedTier = Math.max(TIER_NONE, Math.min(TIER_FAST, speedTier));
        return h;
    }

    /** v3.1.42：仅确凿死链使用该状态（排序最末 + 5s 短缓存），不隐藏条目。 */
    public static SourceHealth failed(String reason, String playKind, int latencyMs) {
        return of(FAILED, reason == null || reason.isEmpty() ? "探测未通过" : reason, playKind, latencyMs);
    }

    /** v3.1.42：证据不足的未验证结论（保留原因、下沉末尾、不写缓存、不隐藏）。 */
    public static SourceHealth unverified(String reason, String playKind, int latencyMs) {
        return of(UNVERIFIED, reason == null || reason.isEmpty() ? "未验证" : reason, playKind, latencyMs);
    }

    /** @deprecated v3.1.40 起任何路径都不再产出未确认态，保留方法仅为兼容旧引用。 */
    @Deprecated
    public static SourceHealth unknown(String reason, String playKind, int latencyMs) {
        return unverified(reason, playKind, latencyMs);
    }

    /** 结果是否已定（OK / FAILED / UNVERIFIED）；PENDING/TESTING 不入缓存。 */
    public boolean isSettled() {
        return state == OK || state == FAILED || state == UNVERIFIED;
    }

    /** 是否允许写入进程内缓存（仅 OK 与确凿死链 FAILED；UNVERIFIED 绝不缓存）。 */
    public boolean isCacheable() {
        return state == OK || state == FAILED;
    }

    /** 是否确凿失败（可用于排序最末；不代表隐藏）。 */
    public boolean isFailed() {
        return state == FAILED;
    }

    /** 速度档中文标签（与右栏 healthReason 同口径）。 */
    public static String speedLabel(int tier) {
        switch (tier) {
            case TIER_FAST:
                return "快";
            case TIER_MID:
                return "中";
            case TIER_SLOW:
                return "慢";
            default:
                return "";
        }
    }

    /** 状态中文标签（与右栏 tvChannelArrow 复用同一口径；不用「不可用」绝对措辞）。 */
    public static String stateLabel(int state) {
        switch (state) {
            case TESTING:
                return "检测中";
            case OK:
                return "可用";
            case FAILED:
                return "探测未通过";
            case UNVERIFIED:
                return "未验证";
            default:
                return "";
        }
    }

    public SourceHealth copy() {
        SourceHealth h = new SourceHealth();
        h.state = state;
        h.reason = reason == null ? "" : reason;
        h.playKind = playKind == null ? "" : playKind;
        h.key = key == null ? "" : key;
        h.testedAt = testedAt;
        h.latencyMs = latencyMs;
        h.speedKBps = speedKBps;
        h.speedTier = speedTier;
        h.detailSoft = detailSoft == null ? "" : detailSoft;
        h.noteHint = noteHint == null ? "" : noteHint;
        return h;
    }

    @Override
    public String toString() {
        return "SourceHealth{state=" + stateLabel(state) + ", kind=" + playKind
                + ", reason=" + reason + ", latency=" + latencyMs + "ms"
                + ", speed=" + speedKBps + "KB/s(" + speedLabel(speedTier) + ")}";
    }
}
