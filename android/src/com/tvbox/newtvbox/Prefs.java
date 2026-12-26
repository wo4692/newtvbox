package com.tvbox.newtvbox;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.HashSet;
import java.util.Set;

/** 按配置地址独立持久化数据源定制与筛选偏好。 */
public final class Prefs {
    private static final String GLOBAL = "ntb_global";
    private static final String PER_CONFIG = "ntb_cfg_";

    private Prefs() {}

    private static SharedPreferences global(Context ctx) {
        return ctx.getSharedPreferences(GLOBAL, Context.MODE_PRIVATE);
    }

    private static SharedPreferences per(Context ctx, String configId) {
        String safe = configId == null ? ConfigLoader.DEFAULT_CONFIG_ID : configId;
        return ctx.getSharedPreferences(PER_CONFIG + Integer.toHexString(safe.hashCode()), Context.MODE_PRIVATE);
    }

    public static String getConfigUrl(Context ctx) {
        return global(ctx).getString("config_url", ConfigLoader.DEFAULT_CONFIG_ID);
    }

    public static void setConfigUrl(Context ctx, String url) {
        global(ctx).edit().putString("config_url", url).apply();
    }

    public static String getVodApiUrl(Context ctx) {
        return global(ctx).getString("vod_api_url", "");
    }

    public static void setVodApiUrl(Context ctx, String url) {
        global(ctx).edit().putString("vod_api_url", url).apply();
    }

    public static Set<String> getSet(SharedPreferences sp, String key) {
        Set<String> out = new HashSet<String>();
        String raw = sp.getString(key, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) out.add(arr.getString(i));
        } catch (Exception ignored) {}
        return out;
    }

    public static void putSet(SharedPreferences sp, String key, Set<String> values) {
        JSONArray arr = new JSONArray();
        if (values != null) {
            for (String s : values) arr.put(s);
        }
        sp.edit().putString(key, arr.toString()).apply();
    }

    public static Set<String> getHidden(Context ctx, String configId) {
        return getSet(per(ctx, configId), "hidden");
    }

    public static void setHidden(Context ctx, String configId, Set<String> hidden) {
        putSet(per(ctx, configId), "hidden", hidden);
    }

    public static Set<String> getFeatured(Context ctx, String configId) {
        return getSet(per(ctx, configId), "featured");
    }

    public static void setFeatured(Context ctx, String configId, Set<String> featured) {
        putSet(per(ctx, configId), "featured", featured);
    }

    public static boolean getAutoFilter(Context ctx, String configId) {
        return per(ctx, configId).getBoolean("auto_filter", true);
    }

    public static void setAutoFilter(Context ctx, String configId, boolean on) {
        per(ctx, configId).edit().putBoolean("auto_filter", on).apply();
    }

    public static boolean getStrict(Context ctx) {
        return global(ctx).getBoolean("strict", true);
    }

    public static void setStrict(Context ctx, boolean on) {
        global(ctx).edit().putBoolean("strict", on).apply();
    }

    public static Set<String> getGenres(Context ctx, String configId) {
        return getSet(per(ctx, configId), "genres");
    }

    public static void setGenres(Context ctx, String configId, Set<String> genres) {
        putSet(per(ctx, configId), "genres", genres);
    }

    public static double getMinRating(Context ctx, String configId) {
        return per(ctx, configId).getFloat("min_rating", 0f);
    }

    public static void setMinRating(Context ctx, String configId, double min) {
        per(ctx, configId).edit().putFloat("min_rating", (float) min).apply();
    }

    public static String getMediaType(Context ctx, String configId) {
        return per(ctx, configId).getString("media_type", "movie");
    }

    public static void setMediaType(Context ctx, String configId, String type) {
        per(ctx, configId).edit().putString("media_type", type).apply();
    }
}
