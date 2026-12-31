package com.github.tvbox.osc.pin.content;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 内容库动态发现的一个热播分组（group key + 卡片列表）。 */
public final class OwnHomeGroup implements Serializable {

    public String key = "";
    public String title = "";
    public int total;
    public List<ChartCard> cards = new ArrayList<>();

    public OwnHomeGroup() {
    }

    public OwnHomeGroup(String key, String title) {
        this.key = key == null ? "" : key;
        this.title = title == null ? "" : title;
    }
}
