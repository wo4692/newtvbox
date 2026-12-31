package com.github.tvbox.osc.pin.content;

/** 榜单条目数据结构分类（按字段判定，不按榜单 key 名猜测）。 */
public enum ChartItemKind {
    /** 内容库 TMDB 卡：有正整数 tmdb_id、四频道 work_type、可解析的整型 id。 */
    TMDB_CARD,
    /** 外源榜卡（db\d+ / tt\d+ 等）：无 tmdb_id，绝不构造 WorkMeta 身份。 */
    EXTERNAL_CARD
}
