package com.github.tvbox.osc.pin.health;

/**
 * v3.1.32 片源健康检测结果模型。
 *
 * <p><b>仅内存</b>：本对象只在 {@link SourceHealthStore}（LRU + TTL 进程内缓存）与
 * {@link com.github.tvbox.osc.pin.match.ChannelEntry} 的 transient 字段中流转，
 * <b>不写入</b> {@code PinBindingStore}、不落盘、不含任何可复用的播放 URL。</p>
 *
 * <p>v3.1.40 二态语义：{@code PENDING} 未开始 / {@code TESTING} 检测中 / {@code OK} 可用 /
 * {@code FAILED} 不可用（带明确原因）。{@code UNKNOWN} 不再产出与缓存，仅保留常量兼容旧引用。</p>
 */
public final class SourceHealth {

    public static final int PENDING = 0;
    public static final int TESTING = 1;
    public static final int OK = 2;
    public static final int FAILED = 3;
    /** @deprecated v3.1.40 起二态判定，任何路径不再产出/缓存该状态。 */
    @Deprecated
    public static final int UNKNOWN = 4;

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
     * v3.1.40 X1：详情二次校验 soft 级提示（仅单项片名不符）。
     * 仅作右栏 Note 展示，<b>不影响</b>健康状态与速度档；纯内存字段。
     */
    public String detailSoft = "";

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

    public static SourceHealth failed(String reason, String playKind, int latencyMs) {
        return of(FAILED, reason == null || reason.isEmpty() ? "检测失败" : reason, playKind, latencyMs);
    }

    /** @deprecated v3.1.40 起任何路径都不再产出未确认态，保留方法仅为兼容旧引用。 */
    @Deprecated
    public static SourceHealth unknown(String reason, String playKind, int latencyMs) {
        return of(UNKNOWN, reason == null || reason.isEmpty() ? "检测失败" : reason, playKind, latencyMs);
    }

    /** v3.1.40：结果是否已定（两态：OK / FAILED）；PENDING/TESTING 不入缓存。 */
    public boolean isSettled() {
        return state == OK || state == FAILED;
    }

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

    /** 状态中文标签（与右栏 tvChannelArrow 复用同一口径；UNKNOWN 不再展示）。 */
    public static String stateLabel(int state) {
        switch (state) {
            case TESTING:
                return "检测中";
            case OK:
                return "可用";
            case FAILED:
                return "不可用";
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
        return h;
    }

    @Override
    public String toString() {
        return "SourceHealth{state=" + stateLabel(state) + ", kind=" + playKind
                + ", reason=" + reason + ", latency=" + latencyMs + "ms"
                + ", speed=" + speedKBps + "KB/s(" + speedLabel(speedTier) + ")}";
    }
}
