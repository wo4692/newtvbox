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

    public static Set<String> getManualHidden(Context ctx, String configId) {
        return getSet(per(ctx, configId), "manual_hidden");
    }

    public static void setManualHidden(Context ctx, String configId, Set<String> keys) {
        putSet(per(ctx, configId), "manual_hidden", keys);
    }

    /** 用户显式点选的精选源 key。 */
    public static Set<String> getUserPinned(Context ctx, String configId) {
        return getSet(per(ctx, configId), "user_pinned");
    }

    public static void setUserPinned(Context ctx, String configId, Set<String> keys) {
        putSet(per(ctx, configId), "user_pinned", keys);
    }

    /** 用户自定义精选关键词（命中源名称或 key）。 */
    public static Set<String> getCustomFeatured(Context ctx, String configId) {
        return getSet(per(ctx, configId), "custom_featured");
    }

    public static void setCustomFeatured(Context ctx, String configId, Set<String> keywords) {
        putSet(per(ctx, configId), "custom_featured", keywords);
    }

    /** 用户已绑定账号、不再视为失效风险的源。 */
    public static Set<String> getBound(Context ctx, String configId) {
        return getSet(per(ctx, configId), "bound");
    }

    public static void setBound(Context ctx, String configId, Set<String> keys) {
        putSet(per(ctx, configId), "bound", keys);
    }

    public static boolean getAutoFilter(Context ctx, String configId) {
        return per(ctx, configId).getBoolean("auto_filter", true);
    }

    public static void setAutoFilter(Context ctx, String configId, boolean on) {
        per(ctx, configId).edit().putBoolean("auto_filter", on).apply();
    }

    public static boolean getAutoFilterAccount(Context ctx, String configId) {
        return per(ctx, configId).getBoolean("auto_filter_account", true);
    }

    public static void setAutoFilterAccount(Context ctx, String configId, boolean on) {
        per(ctx, configId).edit().putBoolean("auto_filter_account", on).apply();
    }

    public static int getFeaturedLimit(Context ctx, String configId) {
        return per(ctx, configId).getInt("featured_limit", 8);
    }

    public static void setFeaturedLimit(Context ctx, String configId, int limit) {
        per(ctx, configId).edit().putInt("featured_limit", limit).apply();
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
