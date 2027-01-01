package com.github.tvbox.osc.pin.similar;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinApiService;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.pin.meta.WorkMeta;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 相似影片 JSON → {@link SimilarCard} 严格映射（v3.1.36）。
 *
 * <p>身份以后端 {@code id} 正负号 + {@code work_type} 为权威：
 * {@code id > 0} → movie / {@code tmdbId = id}；{@code id < 0}（排除 {@link Long#MIN_VALUE}）
 * → {@code tmdbId = -id} / {@code mediaType = WorkMeta.mediaTypeOfWorkType(normalizeWorkType(work_type))}。
 * 外源 {@code db.../tt...} 解析失败直接丢弃，绝不伪造身份或标题种子。</p>
 *
 * <p>展示：{@code raw_sim}/{@code score} 仅排序依据不显百分比；poster 经
 * {@link PosterResolver#normalizePath(String)} 收敛 w500；{@code vote_avg ∈ (0,10]} 才显角标；
 * 片名 title → title_orig → 「未命名」；{@code year ∈ [1800,2100]} 才展示年份，超界按 0 处理。</p>
 */
public final class SimilarCardMapper {

    private SimilarCardMapper() {
    }

    /** 解析顶层响应并产出可直接入列的 Top10（过滤 ready:false、非法身份、空项）。 */
    public static List<SimilarCard> parseItems(SimilarResponse response, int limit) {
        List<SimilarCard> out = new ArrayList<SimilarCard>();
        if (response == null || !response.ready || response.items == null) return out;
        int max = limit > 0 ? limit : SimilarEndpoints.LIMIT;
        for (JSONObject o : response.items) {
            if (out.size() >= max) break;
            SimilarCard card = parseCard(o);
            if (card != null) out.add(card);
        }
        return out;
    }

    /** 单条 hot_card → SimilarCard；身份非法或条目未就绪返回 null。 */
    public static SimilarCard parseCard(JSONObject o) {
        if (o == null) return null;
        if (!o.optBoolean("ready", true)) return null;

        // 只认纯数字带符号 id；db.../tt... 等外源 ID 直接丢弃
        String rawId = o.optString("id", "");
        if (TextUtils.isEmpty(rawId)) return null;
        long signedId;
        try {
            signedId = Long.parseLong(rawId.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
        if (signedId == 0L || signedId == Long.MIN_VALUE) return null;

        String workType = PinApiService.normalizeWorkType(o.optString("work_type", ""));
        if (!PinConfig.isKnownChannel(workType)) return null;

        long tmdbId;
        if (signedId > 0L) {
            // 正 id 专属电影命名空间；与 work_type=series/variety/anime 冲突时丢弃
            if (!PinConfig.CH_MOVIE.equals(workType)) return null;
            tmdbId = signedId;
        } else {
            // 负 id → tmdbId = -id，mediaType 严格由既有 WorkMeta 映射得到
            tmdbId = -signedId;
            String mediaType = WorkMeta.mediaTypeOfWorkType(workType);
            if (TextUtils.isEmpty(mediaType) || PinConfig.CH_MOVIE.equals(workType)) return null;
        }
        if (tmdbId <= 0L) return null;

        String title = clean(o.optString("title", ""));
        String titleOrig = clean(o.optString("title_orig", ""));
        String displayTitle = !TextUtils.isEmpty(title) ? title
                : (!TextUtils.isEmpty(titleOrig) ? titleOrig : "未命名");
        String poster = PosterResolver.normalizePath(o.optString("poster", ""));
        double voteAvg = safeDouble(o.optDouble("vote_avg", 0d));
        int rawYear = o.optInt("year", 0);
        int year = rawYear >= 1800 && rawYear <= 2100 ? rawYear : 0;
        List<String> genres = parseGenres(o.optJSONArray("genres"));
        double rawSim = safeDouble(firstDouble(o, "raw_sim", "rawSim"));
        double score = safeDouble(toDouble(o.opt("score")));

        return new SimilarCard(signedId, tmdbId, workType, displayTitle, titleOrig,
                poster, voteAvg, year, genres, rawSim, score, true);
    }

    private static List<String> parseGenres(JSONArray arr) {
        List<String> out = new ArrayList<String>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            Object item = arr.opt(i);
            if (item == null) continue;
            if (item instanceof JSONObject) {
                JSONObject g = (JSONObject) item;
                String name = clean(g.optString("name", g.optString("title", "")));
                if (!name.isEmpty()) out.add(name);
            } else {
                String s = clean(String.valueOf(item));
                if (!s.isEmpty() && !"null".equals(s)) out.add(s);
            }
        }
        return out;
    }

    /** 兼容数值/字符串两种 JSON 表示（raw_sim 常见字符串化小数）。 */
    private static double firstDouble(JSONObject o, String key1, String key2) {
        if (o.has(key1)) return toDouble(o.opt(key1));
        if (o.has(key2)) return toDouble(o.opt(key2));
        return 0d;
    }

    private static double toDouble(Object v) {
        if (v == null) return 0d;
        if (v instanceof Number) return ((Number) v).doubleValue();
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (NumberFormatException ignored) {
            return 0d;
        }
    }

    private static double safeDouble(double d) {
        return Double.isNaN(d) || Double.isInfinite(d) ? 0d : d;
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }
}
