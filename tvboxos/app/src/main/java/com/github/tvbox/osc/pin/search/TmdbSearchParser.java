package com.github.tvbox.osc.pin.search;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.util.SeasonTitle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * v3.1.4 TMDB {@code /search/multi} 解析器。
 *
 * <p>规则：</p>
 * <ul>
 *   <li>影人：同 id 去重；保留「query 归一化后与中文名/原名归一化互为子串」的条目（过滤「爱德华·刘易斯」类
 *       明显无关模糊命中）；同名不同 id 的真实条目全部保留；排序：有头像优先 → popularity 降序 → id 升序；</li>
 *   <li>影视：按 {@code mediaType + ":" + tmdbId} 去重（同条目跨类型不合并），保持 TMDB 返回顺序；</li>
 *   <li>空 query 直接返回空结果。</li>
 * </ul>
 *
 * <p>v3.1.18：{@link #filterVideosBySeason(TmdbSearchResult, String, boolean)} 负责带季查询的影视过滤
 * （季号一致优先，基名回退阶段的无季条目只保留 tv），影人列表原样保留。</p>
 */
public final class TmdbSearchParser {

    /** v3.1.21：宽松召回结果上限（影人 12 / 影视 40）。 */
    private static final int MAX_PERSONS = 12;
    private static final int MAX_VIDEOS = 40;

    private TmdbSearchParser() {
    }

    public static TmdbSearchResult parseMulti(JSONObject json, String query) {
        TmdbSearchResult raw = new TmdbSearchResult();
        collectMulti(json, query, raw);
        return finalizeMulti(raw, query);
    }

    /**
     * v3.1.21：把一次 {@code /search/multi}（或 {@code /search/person} 转换后的}响应收集到累加器，
     * 按 {@code person.id} 与 {@code mediaType:tmdbId} 并集去重；不做相关性过滤，留待
     * {@link #finalizeMulti} 用原始查询统一打分排序，供宽松召回多路合并使用。
     */
    public static void collectMulti(JSONObject json, String query, TmdbSearchResult out) {
        if (out == null) return;
        if (TextUtils.isEmpty(out.query)) out.query = query == null ? "" : query;
        if (json == null) return;
        JSONArray results = json.optJSONArray("results");
        if (results == null) return;
        LinkedHashMap<Long, TmdbPerson.Item> personMap = new LinkedHashMap<>();
        for (TmdbPerson.Item p : out.persons) {
            if (p != null && p.id > 0) personMap.put(p.id, p);
        }
        LinkedHashMap<String, TmdbVideoItem> videoMap = new LinkedHashMap<>();
        for (TmdbVideoItem v : out.videos) {
            if (v != null && v.tmdbId > 0) videoMap.put(v.mediaType + ":" + v.tmdbId, v);
        }
        for (int i = 0; i < results.length(); i++) {
            JSONObject o = results.optJSONObject(i);
            if (o == null) continue;
            String mediaType = PinText.jsonStr(o, "media_type");
            if ("person".equals(mediaType)) {
                TmdbPerson.Item item = parsePerson(o);
                if (item != null && !personMap.containsKey(item.id)) {
                    personMap.put(item.id, item);
                    out.persons.add(item);
                }
            } else if ("movie".equals(mediaType) || "tv".equals(mediaType)) {
                TmdbVideoItem v = parseVideo(o, mediaType);
                if (v == null) continue;
                String key = v.mediaType + ":" + v.tmdbId;
                if (!videoMap.containsKey(key)) {
                    videoMap.put(key, v);
                    out.videos.add(v);
                }
            }
        }
    }

    /** 对多路合并的原始数据按原始查询打分、过滤、排序并截断上限。 */
    public static TmdbSearchResult finalizeMulti(TmdbSearchResult raw, String query) {
        TmdbSearchResult out = new TmdbSearchResult();
        out.query = query == null ? "" : query;
        out.usedBaseFallback = raw != null && raw.usedBaseFallback;
        String qNorm = PinText.norm(out.query);
        // G6：纯标点/emoji 归一化为空前置拦截，不发请求/不解析
        if (raw == null || qNorm.isEmpty()) return out;

        List<Scored<TmdbPerson.Item>> scoredPersons = new ArrayList<>();
        LinkedHashMap<Long, TmdbPerson.Item> personSeen = new LinkedHashMap<>();
        if (raw.persons != null) {
            for (TmdbPerson.Item item : raw.persons) {
                if (item == null || item.id <= 0 || personSeen.containsKey(item.id)) continue;
                int score = scoreOf(qNorm, item.name, item.originalName, item.enName);
                if (score <= 0) continue;
                personSeen.put(item.id, item);
                scoredPersons.add(new Scored<TmdbPerson.Item>(item, score));
            }
        }
        Collections.sort(scoredPersons, new Comparator<Scored<TmdbPerson.Item>>() {
            @Override
            public int compare(Scored<TmdbPerson.Item> a, Scored<TmdbPerson.Item> b) {
                if (a.score != b.score) return b.score - a.score;
                boolean pa = !TextUtils.isEmpty(a.value.profilePath);
                boolean pb = !TextUtils.isEmpty(b.value.profilePath);
                if (pa != pb) return pa ? -1 : 1;
                if (a.value.popularity != b.value.popularity) {
                    return a.value.popularity > b.value.popularity ? -1 : 1;
                }
                return a.value.id < b.value.id ? -1 : (a.value.id == b.value.id ? 0 : 1);
            }
        });
        // v3.1.21-FIX：恢复有头像优先裁剪，但仅在超过上限时才优先保留有头像者，
        // 保证「爱德华」「刘易斯」等 token 命中的相关影人在未超限时不被裁掉
        if (scoredPersons.size() <= MAX_PERSONS) {
            for (Scored<TmdbPerson.Item> sp : scoredPersons) out.persons.add(sp.value);
        } else {
            for (Scored<TmdbPerson.Item> sp : scoredPersons) {
                if (out.persons.size() >= MAX_PERSONS) break;
                if (!TextUtils.isEmpty(sp.value.profilePath)) out.persons.add(sp.value);
            }
            for (Scored<TmdbPerson.Item> sp : scoredPersons) {
                if (out.persons.size() >= MAX_PERSONS) break;
                if (TextUtils.isEmpty(sp.value.profilePath)) out.persons.add(sp.value);
            }
        }

        List<Scored<TmdbVideoItem>> scoredVideos = new ArrayList<>();
        LinkedHashMap<String, TmdbVideoItem> videoSeen = new LinkedHashMap<>();
        if (raw.videos != null) {
            for (TmdbVideoItem v : raw.videos) {
                if (v == null || v.tmdbId <= 0) continue;
                String key = v.mediaType + ":" + v.tmdbId;
                if (videoSeen.containsKey(key)) continue;
                videoSeen.put(key, v);
                int score = scoreOf(qNorm, v.title, v.originalTitle);
                // v3.1.21-FIX：完全无关的影视条目一律不进结果（双字滑窗召回的噪声）
                if (score <= 0) continue;
                scoredVideos.add(new Scored<TmdbVideoItem>(v, score));
            }
        }
        Collections.sort(scoredVideos, new Comparator<Scored<TmdbVideoItem>>() {
            @Override
            public int compare(Scored<TmdbVideoItem> a, Scored<TmdbVideoItem> b) {
                if (a.score != b.score) return b.score - a.score;
                if (a.value.popularity != b.value.popularity) {
                    return a.value.popularity > b.value.popularity ? -1 : 1;
                }
                return a.value.tmdbId < b.value.tmdbId ? -1 : (a.value.tmdbId == b.value.tmdbId ? 0 : 1);
            }
        });
        for (int i = 0; i < scoredVideos.size() && out.videos.size() < MAX_VIDEOS; i++) {
            TmdbVideoItem v = scoredVideos.get(i).value;
            out.videos.add(v);
            if (v.isTv()) out.tvs.add(v);
            else out.movies.add(v);
        }
        return out;
    }

    private static final class Scored<T> {
        final T value;
        final int score;

        Scored(T value, int score) {
            this.value = value;
            this.score = score;
        }
    }

    /**
     * 过滤 + 去重 + 排序影人列表（供 multi 解析与 {@code /search/person} 补查共用）。
     */
    public static List<TmdbPerson.Item> filterAndSortPersons(String query, List<TmdbPerson.Item> source) {
        TmdbSearchResult raw = new TmdbSearchResult();
        raw.query = query == null ? "" : query;
        if (source != null) raw.persons.addAll(source);
        return finalizeMulti(raw, query).persons;
    }

    /** 相关性打分：精确 100 &gt; 前缀 80 &gt; 包含 60 &gt; bigram/首字 token 30；0 表示不匹配。 */
    private static int scoreOf(String qNorm, String... names) {
        if (qNorm.isEmpty()) return 0;
        int best = 0;
        for (String raw : names) {
            String n = PinText.norm(raw);
            if (n.isEmpty()) continue;
            int s;
            if (n.equals(qNorm)) {
                s = 100;
            } else if (n.startsWith(qNorm)) {
                s = 80;
            } else if (n.contains(qNorm) || (qNorm.length() >= 2 && qNorm.contains(n))) {
                s = 60;
            } else if (shareBigram(qNorm, n) || qNorm.charAt(0) == n.charAt(0)) {
                s = 30;
            } else {
                s = 0;
            }
            if (s > best) best = s;
            if (best == 100) return 100;
        }
        return best;
    }

    /** 共享 CJK/字母双字滑窗（bigram）判定。 */
    private static boolean shareBigram(String qNorm, String n) {
        for (int i = 0; i + 2 <= qNorm.length(); i++) {
            if (n.contains(qNorm.substring(i, i + 2))) return true;
        }
        return false;
    }

    /** 宽松匹配：互为子串 ∨ 共享 bigram ∨ 首字命中（空姓名字段忽略）。 */
    private static boolean matchQuery(String qNorm, String... names) {
        return scoreOf(qNorm, names) > 0;
    }

    private static TmdbPerson.Item parsePerson(JSONObject o) {
        long id = o.optLong("id", 0L);
        if (id <= 0) return null;
        TmdbPerson.Item item = new TmdbPerson.Item();
        item.id = id;
        item.name = PinText.jsonStr(o, "name");
        item.originalName = PinText.jsonStr(o, "original_name");
        item.enName = TmdbPerson.firstAlsoKnownAs(o.optJSONArray("also_known_as"));
        item.profilePath = PinText.jsonStr(o, "profile_path");
        item.knownForDepartment = PinText.jsonStr(o, "known_for_department");
        item.popularity = o.optDouble("popularity", 0d);
        item.knownFor = TmdbPerson.parseKnownFor(o.optJSONArray("known_for"), 2);
        return item;
    }

    /** 解析单条 movie/tv 结果（discover 与 search 共用同一口径）。 */
    /**
     * v3.1.19：解析 TMDB 季详情（{@code /tv/{id}/season/{n}}）。
     *
     * <p>valid 判据（交付总监裁决）：「该季存在且 {@code episode_count > 0} 或有 {@code air_date}」。
     * 补充约束：响应里带 {@code season_number} 且与请求季号不一致，或响应是空对象 → valid = false；
     * 调用方拿到 valid=false 必须丢弃整条结果，不能拿节目级条目冒充。</p>
     */
    public static TmdbSeasonInfo parseSeason(JSONObject json, int season) {
        TmdbSeasonInfo info = new TmdbSeasonInfo();
        info.season = season;
        if (json == null || season <= 0 || json.length() == 0) return info;
        if (json.has("season_number")) {
            int sn = json.optInt("season_number", 0);
            if (sn > 0 && sn != season) return info;
        }
        info.name = PinText.jsonStr(json, "name");
        info.posterPath = PinText.jsonStr(json, "poster_path");
        info.overview = PinText.jsonStr(json, "overview");
        info.airYear = parseYear(PinText.jsonStr(json, "air_date"));
        JSONArray episodes = json.optJSONArray("episodes");
        int epLen = episodes == null ? 0 : episodes.length();
        int epCount = json.optInt("episode_count", 0);
        info.episodeCount = Math.max(epLen, epCount);
        info.valid = info.episodeCount > 0 || info.airYear > 0;
        return info;
    }

    /**
     * v3.1.18：按季号过滤多路搜索结果的影视列表（影人原样保留，由调用方决定是否采用）。
     *
     * <ul>
     *   <li>query 无季号：原样返回（不参与过滤）；</li>
     *   <li>{@code allowUnmarked=false}（阶段 1，原词搜索）：只保留季号一致 + 基名一致的条目；</li>
     *   <li>{@code allowUnmarked=true}（阶段 2，基名回退）：保留基名一致的条目，其中
     *       <b>无季标记的条目只保留 tv</b>（交付总监裁决①），其它季仍排除；</li>
     *   <li>排序：稳定分区「有季标记的匹配」在前、「无季基名匹配」在后，组内保持 TMDB 原顺序。</li>
     * </ul>
     */
    public static TmdbSearchResult filterVideosBySeason(TmdbSearchResult src, String query,
                                                        boolean allowUnmarked) {
        if (src == null) return null;
        if (!SeasonTitle.queryHasSeason(query)) return src;
        TmdbSearchResult out = new TmdbSearchResult();
        out.query = src.query;
        out.usedBaseFallback = src.usedBaseFallback;
        out.persons = src.persons == null
                ? new ArrayList<TmdbPerson.Item>() : new ArrayList<TmdbPerson.Item>(src.persons);
        List<TmdbVideoItem> marked = new ArrayList<>();
        List<TmdbVideoItem> unmarked = new ArrayList<>();
        if (src.videos != null) {
            for (TmdbVideoItem v : src.videos) {
                if (v == null) continue;
                int cls = classifyBySeason(query, v, allowUnmarked);
                if (cls == 1) marked.add(v);
                else if (cls == 2) unmarked.add(v);
            }
        }
        for (TmdbVideoItem v : marked) {
            out.videos.add(v);
            if (v.isTv()) out.tvs.add(v);
            else out.movies.add(v);
        }
        for (TmdbVideoItem v : unmarked) {
            out.videos.add(v);
            if (v.isTv()) out.tvs.add(v);
            else out.movies.add(v);
        }
        return out;
    }

    /**
     * 单条影视的季号归类：1 = 带季且季号/基名一致；2 = 无季但基名一致（仅 tv，裁决①）；
     * 0 = 不匹配（无季且非 tv、其它季、基名不同、衍生内容）。
     */
    private static int classifyBySeason(String query, TmdbVideoItem v, boolean allowUnmarked) {
        SeasonTitle.Parsed q = SeasonTitle.parseQuery(query);
        String[] titles = {v.title, v.originalTitle};
        boolean unmarkedHit = false;
        for (int i = 0; i < titles.length; i++) {
            String t = titles[i];
            if (t == null || t.isEmpty()) continue;
            SeasonTitle.Parsed p = SeasonTitle.parseCandidate(t, true);
            // v3.1.18-FIX：任一字段解析出「其它季」→ 整条排除
            // （不能因另一个字段无季而被当作无季条目在 allowUnmarked 阶段放行）
            if (p.hasSeason && p.season != q.season) return 0;
            if (!SeasonTitle.matchesTmdb(query, t, allowUnmarked)) continue;
            if (p.hasSeason) return 1;
            unmarkedHit = true;
        }
        if (unmarkedHit && v.isTv()) return 2;
        return 0;
    }

    /** 解析单条 movie/tv 结果（discover 与 search 共用同一口径）。 */
    public static TmdbVideoItem parseVideo(JSONObject o, String mediaType) {
        long id = o.optLong("id", 0L);
        if (id <= 0) return null;
        boolean tv = "tv".equals(mediaType);
        TmdbVideoItem v = new TmdbVideoItem();
        v.tmdbId = id;
        v.mediaType = mediaType;
        v.title = PinText.jsonStr(o, tv ? "name" : "title");
        v.originalTitle = PinText.jsonStr(o, tv ? "original_name" : "original_title");
        if (v.title.isEmpty()) v.title = v.originalTitle;
        // M5：双空标题不得丢片，id>0 即保留，兜底用 TMDB id 占位
        if (v.title.isEmpty()) v.title = String.valueOf(id);
        v.posterPath = PinText.jsonStr(o, "poster_path");
        v.releaseDate = PinText.jsonStr(o, tv ? "first_air_date" : "release_date");
        v.year = parseYear(v.releaseDate);
        v.overview = PinText.jsonStr(o, "overview");
        v.voteAvg = o.optDouble("vote_average", 0d);
        v.popularity = o.optDouble("popularity", 0d);
        v.voteCount = o.optInt("vote_count", 0);
        // discover / search 结果中若自带 origin_country（TV discover 必带）与 genre_ids，统一透传
        v.originCountry = parseOriginCountry(o.optJSONArray("origin_country"));
        v.genreIds = parseGenreIds(o.optJSONArray("genre_ids"));
        return v;
    }

    /** ISO 国家代码归一化：去空格、转大写、去重。 */
    private static List<String> parseOriginCountry(JSONArray arr) {
        List<String> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String code = arr.optString(i, "");
            if (TextUtils.isEmpty(code)) continue;
            String upper = code.trim().toUpperCase(java.util.Locale.ROOT);
            if (!upper.isEmpty() && !out.contains(upper)) out.add(upper);
        }
        return out;
    }

    private static List<Integer> parseGenreIds(JSONArray arr) {
        List<Integer> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            int id = arr.optInt(i, 0);
            if (id > 0 && !out.contains(id)) out.add(id);
        }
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
}
