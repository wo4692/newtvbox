package com.github.tvbox.osc.pin.model;

import java.io.Serializable;

/**
 * 题材选项。
 * 电影频道用中文字符串题材名（{@link #numeric} = false，{@link #id} = 中文名）；
 * 剧集/综艺/动画频道用数字题材 ID（{@link #numeric} = true，{@link #id} = "10008"）。
 * 两套字典严禁混用。
 */
public final class PinGenreOption implements Serializable {

    public String id;
    public String name;
    public boolean numeric;

    public PinGenreOption() {
    }

    public PinGenreOption(String id, String name, boolean numeric) {
        this.id = id;
        this.name = name;
        this.numeric = numeric;
    }

    public long numericId() {
        try {
            return Long.parseLong(id == null ? "" : id.trim());
        } catch (Throwable th) {
            return 0L;
        }
    }

    public String display() {
        return name == null || name.isEmpty() ? (id == null ? "" : id) : name;
    }

    @Override
    public String toString() {
        return display();
    }
}
