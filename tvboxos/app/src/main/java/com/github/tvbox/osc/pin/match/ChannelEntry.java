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

    public String displayName() {
        return sourceName == null || sourceName.isEmpty() ? sourceKey : sourceName;
    }
}
