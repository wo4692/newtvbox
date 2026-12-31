package com.github.tvbox.osc.pin.content;

import java.io.Serializable;

/** 外源榜条目（豆瓣 Top250 / IMDb Top250 等），仅作浏览与按片名搜索入口。 */
public final class ExternalChartCard implements Serializable {

    public String id = "";
    public String displayTitle = "";
    public String displayPoster = "";
    /** 10 分制角标（rating 字段，0 表示无分）。 */
    public double displayScore;
    public String ratingSource = "";
    public int displayYear;
    /** 仅展示用（movie / tv），不参与身份推导。 */
    public String type = "";
    public double popularity;
    /** 点击时用于严格包含搜索的片名。 */
    public String searchTitle = "";
}
