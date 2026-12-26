package com.tvbox.newtvbox;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** 接口配置地址加载器：支持内置资产、http(s) 地址与本地导入 JSON。 */
public final class ConfigLoader {
    public static final String DEFAULT_CONFIG_ID = "asset:config-fty.json";

    private ConfigLoader() {}

    public static List<Source> load(Context ctx, String location) throws Exception {
        String json;
        if (location == null || location.length() == 0 || location.equals(DEFAULT_CONFIG_ID)) {
            InputStream in = ctx.getAssets().open("config-fty.json");
            json = Catalog.readStream(in);
        } else if (location.startsWith("http://") || location.startsWith("https://")) {
            json = httpGet(location);
        } else if (location.startsWith("content://")) {
            InputStream in = ctx.getContentResolver().openInputStream(Uri.parse(location));
            json = Catalog.readStream(in);
        } else {
            InputStream in = new FileInputStream(location);
            json = Catalog.readStream(in);
        }
        return parseSites(json);
    }

    public static String httpGet(String urlString) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "newtvbox/1.0 (Android TV)");
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) throw new Exception("HTTP " + code);
        String body = Catalog.readStream(in);
        conn.disconnect();
        if (code >= 400) throw new Exception("HTTP " + code);
        return body;
    }

    public static List<Source> parseSites(String json) throws Exception {
        List<Source> sources = new ArrayList<Source>();
        JSONObject root = new JSONObject(json);
        JSONArray arr = root.optJSONArray("sites");
        if (arr == null) return sources;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String key = o.optString("key", "");
            String name = o.optString("name", "");
            if (key.isEmpty() && name.isEmpty()) continue;
            if (key.isEmpty()) key = name;
            String api = o.optString("api", "");
            int type = o.optInt("type", 0);
            int searchable = o.optInt("searchable", 0);
            sources.add(new Source(key, name, api, type, searchable));
        }
        return sources;
    }
}
