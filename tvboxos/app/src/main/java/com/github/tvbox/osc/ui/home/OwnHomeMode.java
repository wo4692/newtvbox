package com.github.tvbox.osc.ui.home;

/** 自有首页导航页类型。 */
public enum OwnHomeMode {
    /** 主页：快捷行 + 四组交错海报。 */
    HOME,
    /** 热播 / *_rank 分组。 */
    HOT,
    /** 榜单浏览（首屏 *_rank + /v1/charts 具名榜子 tab）。 */
    CHART,
    /** 筛选（POST /v1/filter/query）。 */
    FILTER
}
