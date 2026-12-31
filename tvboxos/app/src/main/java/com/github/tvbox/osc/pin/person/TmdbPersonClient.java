package com.github.tvbox.osc.pin.person;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * v3.1.2 TMDB 影人搜索与人物详情客户端。
 *
 * <p>完全复用 {@link TmdbClient#getJson(String, String)} 的 Bearer / UA / zh-CN / en-US 兜底与
 * 30 天磁盘缓存（cacheScope 按地址与凭据隔离）；额外加 64 项、10 分钟内存 LRU 避免连按重复读盘。
 * 日志与异常文案绝不输出 token。</p>
 */
public final class TmdbPersonClient {

    private static final int MEM_MAX = 64;
    private static final long MEM_TTL_MS = TimeUnit.MINUTES.toMillis(10);
    private static final int SEARCH_LIMIT = 8;
    private static final LinkedHashMap<String, CacheEntry> MEM_LRU =
            new LinkedHashMap<String, CacheEntry>(16, 0.75f, true);

    private TmdbPersonClient() {
    }

    private static final class CacheEntry {
        final Object value;
        final long expireAt;

        CacheEntry(Object value, long expireAt) {
            this.value = value;
            this.expireAt = expireAt;
        }
    }

    public static List<TmdbPerson.Item> searchPerson(String query, int page) throws PinException {
        final String q = PinText.safe(query);
        if (TextUtils.isEmpty(q)) return new ArrayList<TmdbPerson.Item>();
        int p = page < 1 ? 1 : page;
        final String rawKey = "person:search:" + q + ":" + p;
        Object mem = memGet(rawKey);
        if (mem instanceof List) {
            return new ArrayList<TmdbPerson.Item>((List<TmdbPerson.Item>) mem);
        }
        if (!TmdbClient.available()) throw new PinException("TMDB 未启用", false, 0);

        HttpUrlBuilder url = new HttpUrlBuilder(endpoint("/search/person"));
        url.add("query", q);
        url.add("language", "zh-CN");
        url.add("include_adult", "false");
        url.add("page", String.valueOf(p));
        JSONObject json = TmdbClient.getJson(url.build(), rawKey);
        JSONArray results = json == null ? null : json.optJSONArray("results");
        ArrayList<TmdbPerson.Item> out = new ArrayList<TmdbPerson.Item>();
        if (results != null) {
            for (int i = 0; i < results.length() && out.size() < SEARCH_LIMIT; i++) {
                JSONObject o = results.optJSONObject(i);
                if (o == null) continue;
                long id = o.optLong("id", 0L);
                if (id <= 0) continue;
                TmdbPerson.Item item = new TmdbPerson.Item();
                item.id = id;
                item.name = PinText.jsonStr(o, "name");
                item.originalName = PinText.jsonStr(o, "original_name");
                item.enName = TmdbPerson.firstAlsoKnownAs(o.optJSONArray("also_known_as"));
                item.profilePath = PinText.jsonStr(o, "profile_path");
                item.knownForDepartment = PinText.jsonStr(o, "known_for_department");
                item.popularity = o.optDouble("popularity", 0d);
                item.knownFor = TmdbPerson.parseKnownFor(o.optJSONArray("known_for"), 2);
                out.add(item);
            }
        }
        memPut(rawKey, out);
        return out;
    }

    public static TmdbPerson.Detail fetchPerson(long personId) throws PinException {
        if (personId <= 0) throw new PinException("TMDB 人物 id 非法", false, 0);
        final String rawKey = "person:detail:" + personId + ":zh-CN:v2";
        Object mem = memGet(rawKey);
        if (mem instanceof TmdbPerson.Detail) return (TmdbPerson.Detail) mem;
        if (!TmdbClient.available()) throw new PinException("TMDB 未启用", false, 0);

        HttpUrlBuilder url = new HttpUrlBuilder(endpoint("/person/" + personId));
        url.add("language", "zh-CN");
        url.add("append_to_response", "movie_credits,tv_credits");
        JSONObject detail = TmdbClient.getJson(url.build(), rawKey);
        if (detail == null) throw new PinException("TMDB 人物信息为空", false, 0);

        TmdbPerson.Detail d = new TmdbPerson.Detail();
        d.id = detail.optLong("id", personId);
        d.name = PinText.jsonStr(detail, "name");
        d.originalName = PinText.jsonStr(detail, "original_name");
        d.biography = PinText.jsonStr(detail, "biography");
        d.birthday = PinText.jsonStr(detail, "birthday");
        d.placeOfBirth = PinText.jsonStr(detail, "place_of_birth");
        d.knownForDepartment = PinText.jsonStr(detail, "known_for_department");
        d.profilePath = PinText.jsonStr(detail, "profile_path");
        d.movieCredits = parseCredits(detail.optJSONObject("movie_credits"), "movie");
        d.tvCredits = parseCredits(detail.optJSONObject("tv_credits"), "tv");

        // I7：中文简介空白 或 缺少英文名行时补取 en-US（命中磁盘缓存则零额外请求）；
        // 失败时不写内存 LRU 与空结果，下次访问可重试，且不影响已解析的中文数据。
        boolean needEn = TextUtils.isEmpty(d.biography.trim())
                || TmdbPerson.nameLines(d.name, "", d.originalName).size() < 2;
        boolean enOk = !needEn;
        if (needEn) {
            try {
                HttpUrlBuilder en = new HttpUrlBuilder(endpoint("/person/" + personId));
                en.add("language", "en-US");
                JSONObject enJson = TmdbClient.getJson(en.build(),
                        "person:detail:" + personId + ":en-US:v2");
                if (enJson != null) {
                    d.biographyEn = PinText.jsonStr(enJson, "biography");
                    d.enName = PinText.jsonStr(enJson, "name");
                    enOk = true;
                }
            } catch (PinException ignored) {
            }
        }
        if (enOk) memPut(rawKey, d);
        return d;
    }

    /** 与 {@code TmdbClient.base()} 同一口径：PinConfig.tmdbBase() 已包含 /3。 */
    private static String endpoint(String path) {
        return PinConfig.tmdbBase() + path;
    }

    /** TMDB 电视剧题材中的真人秀 / 脱口秀 / 新闻节目，不计入「电视剧作品」（避免电视剧掺杂综艺）。 */
    private static boolean isExcludedTvGenre(int[] genreIds) {
        if (genreIds == null || genreIds.length == 0) return false;
        for (int g : genreIds) {
            if (g == 10764 || g == 10767 || g == 10763) return true;
        }
        return false;
    }

    private static int[] parseIntArray(JSONArray arr) {
        if (arr == null || arr.length() == 0) return new int[0];
        int[] out = new int[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            out[i] = arr.optInt(i, 0);
        }
        return out;
    }

    private static List<TmdbCredit> parseCredits(JSONObject block, String mediaType) {
        ArrayList<TmdbCredit> out = new ArrayList<TmdbCredit>();
        if (block == null) return out;
        HashSet<String> seen = new HashSet<String>();
        String titleKey = "movie".equals(mediaType) ? "title" : "name";
        String origKey = "movie".equals(mediaType) ? "original_title" : "original_name";
        String dateKey = "movie".equals(mediaType) ? "release_date" : "first_air_date";

        JSONArray cast = block.optJSONArray("cast");
        if (cast != null) {
            for (int i = 0; i < cast.length(); i++) {
                JSONObject o = cast.optJSONObject(i);
                if (o == null) continue;
                long id = o.optLong("id", 0L);
                if (id <= 0) continue;
                int[] genres = parseIntArray(o.optJSONArray("genre_ids"));
                if ("tv".equals(mediaType) && isExcludedTvGenre(genres)) continue;
                // v3.1.11：按 mediaType:id 去重（演员优先于导演），同一作品不再重复出现
                String key = mediaType + ":" + id;
                if (!seen.add(key)) continue;
                TmdbCredit c = new TmdbCredit();
                c.tmdbId = id;
                c.mediaType = mediaType;
                c.title = PinText.jsonStr(o, titleKey);
                c.titleOrig = PinText.jsonStr(o, origKey);
                c.date = PinText.jsonStr(o, dateKey);
                c.year = parseYear(c.date);
                c.posterPath = PinText.jsonStr(o, "poster_path");
                c.backdropPath = PinText.jsonStr(o, "backdrop_path");
                c.character = PinText.jsonStr(o, "character");
                c.job = "Actor";
                c.popularity = o.optDouble("popularity", 0d);
                c.voteAvg = o.optDouble("vote_average", 0d);
                c.genreIds = genres;
                out.add(c);
            }
        }
        JSONArray crew = block.optJSONArray("crew");
        if (crew != null) {
            for (int i = 0; i < crew.length(); i++) {
                JSONObject o = crew.optJSONObject(i);
                if (o == null) continue;
                String job = PinText.jsonStr(o, "job");
                if (!"Director".equalsIgnoreCase(job)) continue;
                long id = o.optLong("id", 0L);
                if (id <= 0) continue;
                int[] genres = parseIntArray(o.optJSONArray("genre_ids"));
                if ("tv".equals(mediaType) && isExcludedTvGenre(genres)) continue;
                String key = mediaType + ":" + id;
                if (!seen.add(key)) continue;
                TmdbCredit c = new TmdbCredit();
                c.tmdbId = id;
                c.mediaType = mediaType;
                c.title = PinText.jsonStr(o, titleKey);
                c.titleOrig = PinText.jsonStr(o, origKey);
                c.date = PinText.jsonStr(o, dateKey);
                c.year = parseYear(c.date);
                c.posterPath = PinText.jsonStr(o, "poster_path");
                c.backdropPath = PinText.jsonStr(o, "backdrop_path");
                c.job = "Director";
                c.popularity = o.optDouble("popularity", 0d);
                c.voteAvg = o.optDouble("vote_average", 0d);
                c.genreIds = genres;
                out.add(c);
            }
        }
        Collections.sort(out, new Comparator<TmdbCredit>() {
            @Override
            public int compare(TmdbCredit a, TmdbCredit b) {
                if (a.popularity != b.popularity) {
                    return a.popularity > b.popularity ? -1 : 1;
                }
                if (a.voteAvg != b.voteAvg) {
                    return a.voteAvg > b.voteAvg ? -1 : 1;
                }
                if (a.year != b.year) return b.year - a.year;
                return 0;
            }
        });
        return out;
    }

    private static int parseYear(String date) {
        if (TextUtils.isEmpty(date) || date.length() < 4) return 0;
        try {
            return Integer.parseInt(date.substring(0, 4));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static synchronized Object memGet(String key) {
        CacheEntry e = MEM_LRU.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() > e.expireAt) {
            MEM_LRU.remove(key);
            return null;
        }
        return e.value;
    }

    private static synchronized void memPut(String key, Object value) {
        if (MEM_LRU.size() >= MEM_MAX) {
            Map.Entry<String, CacheEntry> oldest = MEM_LRU.entrySet().iterator().next();
            if (oldest != null) MEM_LRU.remove(oldest.getKey());
        }
        MEM_LRU.put(key, new CacheEntry(value, System.currentTimeMillis() + MEM_TTL_MS));
    }

    /**
     * v3.1.30：仅补写人物详情缓存里「同作品 tmdbId + 同 mediaType 且海报为空」的 credit 海报字段；
     * 不触碰身份/角色/排序/缓存顺序与过期时间，修复影人全部作品页缺海报。
     */
    public static synchronized void patchPoster(long tmdbId, String mediaType, String posterPath) {
        if (tmdbId <= 0 || TextUtils.isEmpty(posterPath)) return;
        for (Map.Entry<String, CacheEntry> e : MEM_LRU.entrySet()) {
            CacheEntry ce = e.getValue();
            Object val = ce == null ? null : ce.value;
            if (!(val instanceof TmdbPerson.Detail)) continue;
            TmdbPerson.Detail d = (TmdbPerson.Detail) val;
            patchCredits(d.movieCredits, "movie", tmdbId, mediaType, posterPath);
            patchCredits(d.tvCredits, "tv", tmdbId, mediaType, posterPath);
        }
    }

    private static void patchCredits(List<TmdbCredit> credits, String creditType,
                                     long tmdbId, String mediaType, String posterPath) {
        if (credits == null) return;
        if (!TextUtils.isEmpty(mediaType) && !mediaType.equals(creditType)) return;
        for (TmdbCredit c : credits) {
            if (c == null || c.tmdbId != tmdbId) continue;
            if (TextUtils.isEmpty(c.posterPath)) c.posterPath = posterPath;
        }
    }

    /** 轻量 HttpUrl 构造器，避免直接暴露 okhttp3 依赖给上层。 */
    private static final class HttpUrlBuilder {
        private final StringBuilder sb;

        HttpUrlBuilder(String base) {
            sb = new StringBuilder(base);
        }

        void add(String key, String value) {
            sb.append(sb.indexOf("?") < 0 ? '?' : '&');
            sb.append(key).append('=').append(encode(value));
        }

        String build() {
            return sb.toString();
        }

        private static String encode(String s) {
            try {
                return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
            } catch (Throwable ignored) {
                return s == null ? "" : s;
            }
        }
    }
}
