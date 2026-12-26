package com.tvbox.newtvbox;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 片库解析：兼容内置演示格式与苹果 CMS VOD JSON 格式。 */
public final class Catalog {
    private Catalog() {}

    public static String readStream(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    public static List<MediaItem> parse(String json) throws Exception {
        List<MediaItem> result = new ArrayList<MediaItem>();
        String text = json == null ? "" : json.trim();
        if (text.length() == 0) return result;
        JSONArray arr;
        if (text.startsWith("[")) {
            arr = new JSONArray(text);
        } else {
            JSONObject root = new JSONObject(text);
            if (root.has("items")) arr = root.getJSONArray("items");
            else if (root.has("list")) arr = root.getJSONArray("list");
            else if (root.has("data") && root.getJSONObject("data").has("list"))
                arr = root.getJSONObject("data").getJSONArray("list");
            else return result;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            MediaItem item = new MediaItem();
            item.title = str(o, "title", str(o, "vod_name", ""));
            if (item.title.isEmpty()) continue;
            item.year = str(o, "year", str(o, "vod_year", ""));
            item.desc = str(o, "desc", str(o, "vod_content", ""));
            item.sourceKey = str(o, "sourceKey", str(o, "vod_play_from", ""));
            item.sourceName = str(o, "sourceName", "");

            String type = str(o, "mediaType", str(o, "type", "")).toLowerCase();
            item.mediaType = (type.contains("tv") || type.contains("剧") || type.contains("电视"))
                    ? "tv" : "movie";

            item.rating = num(o, "rating", num(o, "vod_score", 0));

            JSONArray ga = o.optJSONArray("genres");
            if (ga == null) {
                String raw = str(o, "genres", str(o, "vod_type", ""));
                item.genres = splitGenres(raw);
            } else {
                for (int j = 0; j < ga.length(); j++) {
                    String g = ga.optString(j, "").trim();
                    if (g.length() > 0) item.genres.add(g);
                }
            }
            result.add(item);
        }
        return result;
    }

    public static List<String> splitGenres(String raw) {
        List<String> list = new ArrayList<String>();
        if (raw == null || raw.trim().isEmpty()) return list;
        for (String part : raw.split("[,，/|\\s、;；]+")) {
            String g = part.trim();
            if (g.length() > 0 && !list.contains(g)) list.add(g);
        }
        return list;
    }

    /** 将片库条目轮流映射到当前配置的精选/可视数据源，保证左栏开关立即作用于结果。 */
    public static void mapItemsToSources(List<MediaItem> items, List<Source> sources) {
        if (items == null || sources == null || sources.isEmpty()) return;
        int max = Math.min(sources.size(), 12);
        for (int i = 0; i < items.size(); i++) {
            MediaItem item = items.get(i);
            Source s = sources.get(i % max);
            item.sourceKey = s.key;
            item.sourceName = s.name;
        }
    }

    private static String str(JSONObject o, String key, String fallback) {
        String v = o.optString(key, null);
        return v == null || v.trim().isEmpty() ? fallback : v.trim();
    }

    private static double num(JSONObject o, String key, double fallback) {
        try {
            Object v = o.opt(key);
            if (v == null) return fallback;
            if (v instanceof Number) return ((Number) v).doubleValue();
            String s = v.toString().trim();
            if (s.isEmpty()) return fallback;
            for (String part : s.split("[/分\\s]+")) {
                try { return Double.parseDouble(part); } catch (NumberFormatException ignored) {}
            }
            return fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    /** 从片库收集所有类型，用于筛选 chips。 */
    public static List<String> collectGenres(List<MediaItem> items, String mediaType) {
        List<String> genres = new ArrayList<String>();
        for (MediaItem it : items) {
            if (mediaType != null && mediaType.length() > 0 && !mediaType.equals(it.mediaType)) continue;
            for (String g : it.genres) {
                if (!genres.contains(g)) genres.add(g);
            }
        }
        java.util.Collections.sort(genres);
        return genres;
    }
}
