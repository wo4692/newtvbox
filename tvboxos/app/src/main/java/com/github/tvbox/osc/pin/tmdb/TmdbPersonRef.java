package com.github.tvbox.osc.pin.tmdb;

import android.text.TextUtils;

/**
 * v3.1.4 TMDB 人物引用（简介页导演/主演超链接用）：{@code id} + 展示名 + 角色。
 * <p>{@code id <= 0} 表示仅有姓名（本地库/原接口 seed），点击时需走 {@code /search/person} 反查。</p>
 */
public final class TmdbPersonRef implements java.io.Serializable {

    private static final long serialVersionUID = 314001L;

    public long id;
    public String name = "";
    public String role = "";

    public TmdbPersonRef() {
    }

    public TmdbPersonRef(long id, String name, String role) {
        this.id = id;
        this.name = name == null ? "" : name;
        this.role = role == null ? "" : role;
    }

    public boolean isValid() {
        return id > 0 || !TextUtils.isEmpty(name);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TmdbPersonRef)) return false;
        TmdbPersonRef other = (TmdbPersonRef) o;
        if (id > 0 || other.id > 0) return id == other.id;
        return name == null ? other.name == null : name.equals(other.name);
    }

    @Override
    public int hashCode() {
        if (id > 0) return (int) (id ^ (id >>> 32));
        return name == null ? 0 : name.hashCode();
    }
}
