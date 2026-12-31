package com.github.tvbox.osc.pin.health;

/**
 * v3.1.32 片源健康检测结果模型。
 *
 * <p><b>仅内存</b>：本对象只在 {@link SourceHealthStore}（LRU + TTL 进程内缓存）与
 * {@link com.github.tvbox.osc.pin.match.ChannelEntry} 的 transient 字段中流转，
 * <b>不写入</b> {@code PinBindingStore}、不落盘、不含任何可复用的播放 URL。</p>
 *
 * <p>状态语义：{@code PENDING} 未开始 / {@code TESTING} 检测中 / {@code OK} 可用 /
 * {@code FAILED} 证据充分判不可用 / {@code UNKNOWN} 证据不足（保留展示，不折叠）。</p>
 */
public final class SourceHealth {

    public static final int PENDING = 0;
    public static final int TESTING = 1;
    public static final int OK = 2;
    public static final int FAILED = 3;
    public static final int UNKNOWN = 4;

    public int state = PENDING;
    /** 展示用短原因（如「地址不存在(404)」）；OK/TESTING 为空串，避免污染条目注脚。 */
    public String reason = "";
    /** direct / parse / cloud。 */
    public String playKind = "";
    /** 所属条目 key（sourceKey|vodId）。 */
    public String key = "";
    public long testedAt;
    public int latencyMs;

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
        return of(OK, "", playKind, latencyMs);
    }

    public static SourceHealth failed(String reason, String playKind, int latencyMs) {
        return of(FAILED, reason == null || reason.isEmpty() ? "检测失败" : reason, playKind, latencyMs);
    }

    public static SourceHealth unknown(String reason, String playKind, int latencyMs) {
        return of(UNKNOWN, reason == null || reason.isEmpty() ? "未确认" : reason, playKind, latencyMs);
    }

    /** 结果是否已定（OK/FAILED/UNKNOWN）；PENDING/TESTING 不入缓存。 */
    public boolean isSettled() {
        return state == OK || state == FAILED || state == UNKNOWN;
    }

    public boolean isFailed() {
        return state == FAILED;
    }

    /** 状态中文标签（与右栏 tvChannelArrow 复用同一口径）。 */
    public static String stateLabel(int state) {
        switch (state) {
            case TESTING:
                return "检测中";
            case OK:
                return "可用";
            case FAILED:
                return "不可用";
            case UNKNOWN:
                return "未确认";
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
        return h;
    }

    @Override
    public String toString() {
        return "SourceHealth{state=" + stateLabel(state) + ", kind=" + playKind
                + ", reason=" + reason + ", latency=" + latencyMs + "ms}";
    }
}
