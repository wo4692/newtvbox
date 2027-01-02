package com.github.tvbox.osc.pin.match;

import java.io.Serializable;

/**
 * 右栏「播放源」条目：一个显示中的频道 + 该影片在该频道的匹配结果。
 * {@link #seed} = 由上一页（首页/收藏/历史）带入的片源（置顶且保证可播）。
 */
public final class ChannelEntry implements Serializable {

    public String sourceKey = "";
    public String sourceName = "";
    public String vodId = "";
    public String vodName = "";
    public String note = "";
    public String pic = "";
    public int year;
    /** v3.1.26：片源条目实际年份（0 = 源站未知），用于右栏年份标注与绑定记录。 */
    public int vodYear;
    /** v3.1.26：年份置信度（PinTitleMatch.CONF_HIGH/MEDIUM/GRAY）。 */
    public int confidence;
    /** v3.1.26：是否来自本机绑定表直连。 */
    public boolean bound;
    /** 云盘 等徽标（v3.1.9 起不再输出 ★精选）。 */
    public String badge = "";
    /** true = 上一页带入的片源（置顶）。 */
    public boolean seed;
    /** 匹配得分（仅用于内部排序/调试）。 */
    public int score;

    /**
     * v3.1.42：片源健康度状态（{@link com.github.tvbox.osc.pin.health.SourceHealth} 的
     * PENDING/TESTING/OK/FAILED/UNVERIFIED）。<b>仅内存</b>（transient，不序列化、不落盘、不写绑定表），
     * 仅用于排序与提示，绝不控制可见性。
     */
    public transient int healthState = com.github.tvbox.osc.pin.health.SourceHealth.PENDING;
    /** v3.1.42：健康度展示原因（如「地址不存在(404)」「未验证（云盘私有协议）」）；OK/TESTING 为空串。 */
    public transient String healthReason = "";
    /** @deprecated v3.1.42 起不再产出折叠行，保留 transient 字段兼容旧引用。 */
    @Deprecated
    public transient boolean foldRow;
    /** @deprecated v3.1.42 起不再产出折叠行，保留 transient 字段兼容旧引用。 */
    @Deprecated
    public transient int foldCount;
    /** @deprecated v3.1.42 起不再置灰拦截，所有条目恒常色可点播；保留 transient 字段兼容。 */
    @Deprecated
    public transient boolean demoted;

    // ---------------- v3.1.40：健康检测/排序用内存字段（transient，不序列化不落盘） ----------------
    /** 解析链路类型：direct / parse / cloud（健康结论回写）。 */
    public transient String playKind = "";
    /** 直链测速档位（{@link com.github.tvbox.osc.pin.health.SourceHealth#TIER_*}）。 */
    public transient int speedTier = com.github.tvbox.osc.pin.health.SourceHealth.TIER_NONE;
    /** 作品身份锚点（供 {@code DetailCheck} 详情二次校验），来自简介页 meta。 */
    public transient String workTitle = "";
    public transient int workYear;
    public transient String workType = "";
    public transient int workSeason;
    /**
     * v3.1.40：详情二次校验 soft 提示写入 {@link #note} 前的原备注备份（null = 尚未借用 note）。
     * <b>仅内存</b>（transient，不序列化、不落盘、不写绑定表）；soft 消失时用它恢复原备注。
     */
    public transient String noteOrigin;
    /** 当前季软导向层级：-1 非导向态，0 = L1 准确，1 = L3 未分季（仅内存）。 */
    public transient int guideTier = -1;
    /** L3 卡片标签「未分季」（仅内存）。 */
    public transient String guideTag = "";

    public String displayName() {
        return sourceName == null || sourceName.isEmpty() ? sourceKey : sourceName;
    }
}
