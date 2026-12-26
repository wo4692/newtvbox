package com.tvbox.newtvbox;

public class Source {
    public final String key;
    public final String name;
    public final String api;
    public final int type;
    public final int searchable;

    public Source(String key, String name, String api, int type, int searchable) {
        this.key = key == null ? "" : key;
        this.name = name == null ? "" : name;
        this.api = api == null ? "" : api;
        this.type = type;
        this.searchable = searchable;
    }

    public String label() {
        return name.isEmpty() ? key : name;
    }
}
