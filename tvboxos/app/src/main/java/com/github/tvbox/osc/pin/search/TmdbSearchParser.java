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
 *   <li>影人：同 id + 同名不同 id 一律只留一条（有头像 / 信息完整 / popularity 优先，含别名兜底）；
 *       v3.1.22 仅保留「结果名称归一化后包含关键字」的条目；排序：
 *       相关性降序 → 有头像优先 → 信息完整度 → popularity 降序 → id 升序，上限 12；</li>
 *   <li>影视：按 {@code mediaType + ":" + tmdbId} 去重（同条目跨类型不合并），同样严格包含关键字，
 *       相关性降序 → popularity 降序，上限 40；</li>
 *   <li>空 query 直接返回空结果。</li>
 * </ul>
 *
 * <p>v3.1.18：{@link #filterVideosBySeason(TmdbSearchResult, String, boolean)} 负责带季查询的影视过滤
 * （季号一致优先，基名回退阶段的无季条目只保留 tv），影人列表原样保留。</p>
 */
public final class TmdbSearchParser {

    /** v3.1.22：严格包含召回的结果上限（影人 12 / 影视 40）。 */
    private static final int MAX_PERSONS = 12;
    private static final int MAX_VIDEOS = 40;

    private TmdbSearchParser() {
    }

    /** 解析单次 {@code /search/multi} 响应：按严格包含口径过滤、打分、排序并限流。 */
    public static TmdbSearchResult parseMulti(JSONObject json, String query) {
        TmdbSearchResult raw = new TmdbSearchResult();
        raw.query = query == null ? "" : query;
        if (json == null) return finalizeMulti(raw, query);
        JSONArray results = json.optJSONArray("results");
        if (results == null) return finalizeMulti(raw, query);
        LinkedHashMap<Long, TmdbPerson.Item> personMap = new LinkedHashMap<>();
        LinkedHashMap<String, TmdbVideoItem> videoMap = new LinkedHashMap<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject o = results.optJSONObject(i);
            if (o == null) continue;
            String mediaType = PinText.jsonStr(o, "media_type");
            if ("person".equals(mediaType)) {
                TmdbPerson.Item item = parsePerson(o);
                if (item == null || personMap.containsKey(item.id)) continue;
                personMap.put(item.id, item);
                raw.persons.add(item);
            } else if ("movie".equals(mediaType) || "tv".equals(mediaType)) {
                TmdbVideoItem v = parseVideo(o, mediaType);
                if (v == null) continue;
                String key = v.mediaType + ":" + v.tmdbId;
                if (videoMap.containsKey(key)) continue;
                videoMap.put(key, v);
                raw.videos.add(v);
            }
        }
        return finalizeMulti(raw, query);
    }

    /** 对原始条目按关键字严格包含打分、过滤、排序并截断上限。 */
    public static TmdbSearchResult finalizeMulti(TmdbSearchResult raw, String query) {
        TmdbSearchResult out = new TmdbSearchResult();
        out.query = query == null ? "" : query;
        out.usedBaseFallback = raw != null && raw.usedBaseFallback;
        String qNorm = PinText.norm(out.query);
        // G6：纯标点/emoji 归一化为空前置拦截，不发请求/不解析
        if (raw == null || qNorm.isEmpty()) return out;

        List<Scored<TmdbPerson.Item>> scoredPersons = new ArrayList<>();
        LinkedHashMap<Long, Integer> personIndex = new LinkedHashMap<>();
        LinkedHashMap<String, Integer> personNameIndex = new LinkedHashMap<>();
        if (raw.persons != null) {
            for (TmdbPerson.Item item : raw.persons) {
                if (item == null || item.id <= 0) continue;
                int score = scoreOf(qNorm, item.name, item.originalName, item.enName);
                if (score <= 0) continue;
                Scored<TmdbPerson.Item> next = new Scored<TmdbPerson.Item>(item, score);
                String key = personNameKey(item);
                Integer byId = personIndex.get(item.id);
                Integer byName = key.isEmpty() ? null : personNameIndex.get(key);
                Integer idx = byId != null ? byId : byName;
                if (idx == null) {
                    // 主键不同但存在「同名/别名 + 一方无头像」冲突时，冲突即同名低质占位，按择优口径处理
                    idx = Integer.valueOf(aliasConflictIndex(scoredPersons, item));
                }
                if (idx == null || idx.intValue() < 0) {
                    int pos = scoredPersons.size();
                    personIndex.put(item.id, pos);
                    if (!key.isEmpty()) personNameIndex.put(key, pos);
                    scoredPersons.add(next);
                } else if (betterPersonForSameSlot(item, scoredPersons.get(idx.intValue()).value)) {
                    // 同 id / 同主名 / 别名冲突只保留一条且放在首次出现位置，槽位内按有头像硬优先择优
                    scoredPersons.set(idx.intValue(), next);
                    rebuildPersonIndex(scoredPersons, personIndex, personNameIndex);
                }
                // 候选不优于已保留条目：直接丢弃（低质无头像占位不再重复出现）
            }
        }
        Collections.sort(scoredPersons, new Comparator<Scored<TmdbPerson.Item>>() {
            @Override
            public int compare(Scored<TmdbPerson.Item> a, Scored<TmdbPerson.Item> b) {
                return comparePerson(a, b);
            }
        });
        // 有头像优先裁剪（仅在超过上限时生效，避免把严格包含的相关影人误裁）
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
        LinkedHashMap<String, Integer> videoIndex = new LinkedHashMap<>();
        if (raw.videos != null) {
            for (TmdbVideoItem v : raw.videos) {
                if (v == null || v.tmdbId <= 0) continue;
                // 修正：先打分再登记 key，避免同 key 首条不匹配误杀后续匹配条目
                int score = scoreOf(qNorm, v.title, v.originalTitle);
                if (score <= 0) continue;
                String key = v.mediaType + ":" + v.tmdbId;
                Scored<TmdbVideoItem> next = new Scored<TmdbVideoItem>(v, score);
                Integer idx = videoIndex.get(key);
                if (idx == null) {
                    videoIndex.put(key, scoredVideos.size());
                    scoredVideos.add(next);
                } else if (betterVideo(next, scoredVideos.get(idx.intValue()))) {
                    scoredVideos.set(idx.intValue(), next);
                }
            }
        }
        Collections.sort(scoredVideos, new Comparator<Scored<TmdbVideoItem>>() {
            @Override
            public int compare(Scored<TmdbVideoItem> a, Scored<TmdbVideoItem> b) {
                if (a.score != b.score) return b.score - a.score;
                double pa = Double.isNaN(a.value.popularity) ? 0d : a.value.popularity;
                double pb = Double.isNaN(b.value.popularity) ? 0d : b.value.popularity;
                if (pa != pb) {
                    return pa > pb ? -1 : 1;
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

    /** 同 key 内比较：分数更高者优先，分数相同时取信息更完整者；并列时保留先出现者。 */
    private static boolean betterVideo(Scored<TmdbVideoItem> a, Scored<TmdbVideoItem> b) {
        if (a.score != b.score) return a.score > b.score;
        return completenessOf(a.value) > completenessOf(b.value);
    }

    /** 同名/别名冲突槽位内的择优：profilePath 非空硬优先 → 信息完整度 → popularity → id。
     *  score 只用于不同名字条目的展示排序，不得让无头像占位凭次字段高分顶掉有头像条目。 */
    private static boolean betterPersonForSameSlot(TmdbPerson.Item candidate, TmdbPerson.Item kept) {
        return betterPersonItem(candidate, kept) < 0;
    }

    /** 影人展示排序：score → profilePath 非空硬优先 → 信息完整度 → popularity 降序 → id 升序稳定。 */
    private static int comparePerson(Scored<TmdbPerson.Item> a, Scored<TmdbPerson.Item> b) {
        if (a.score != b.score) return b.score - a.score;
        return betterPersonItem(a.value, b.value);
    }

    /** 无 score 的影人择优（同名槽位内与 finalDedupe 共用），口径与 comparePerson 后段一致。 */
    private static int betterPersonItem(TmdbPerson.Item a, TmdbPerson.Item b) {
        boolean pa = !TextUtils.isEmpty(a.profilePath);
        boolean pb = !TextUtils.isEmpty(b.profilePath);
        if (pa != pb) return pa ? -1 : 1;
        int ca = personCompleteness(a), cb = personCompleteness(b);
        if (ca != cb) return cb - ca;
        double popA = Double.isNaN(a.popularity) ? 0d : a.popularity;
        double popB = Double.isNaN(b.popularity) ? 0d : b.popularity;
        if (popA != popB) return popA > popB ? -1 : 1;
        return a.id < b.id ? -1 : (a.id == b.id ? 0 : 1);
    }

    /** 影人主名归一化键（name → enName → originalName）。 */
    private static String personNameKey(TmdbPerson.Item p) {
        return PinText.norm(p == null ? "" : p.pickName());
    }

    /** 替换槽位后全量重建 id / 主名索引，避免旧键残留或误删其它槽位的映射。 */
    private static void rebuildPersonIndex(List<Scored<TmdbPerson.Item>> scored,
                                           LinkedHashMap<Long, Integer> personIndex,
                                           LinkedHashMap<String, Integer> personNameIndex) {
        personIndex.clear();
        personNameIndex.clear();
        for (int i = 0; i < scored.size(); i++) {
            TmdbPerson.Item p = scored.get(i).value;
            personIndex.put(p.id, Integer.valueOf(i));
            String key = personNameKey(p);
            if (!key.isEmpty() && !personNameIndex.containsKey(key)) {
                personNameIndex.put(key, Integer.valueOf(i));
            }
        }
    }

    /** 替换槽位后全量重建终检去重的 id / 主名索引（与 finalizeMulti 同口径）。 */
    private static void rebuildPersonIndexPlain(List<TmdbPerson.Item> persons,
                                                LinkedHashMap<Long, Integer> seen,
                                                LinkedHashMap<String, Integer> seenNames) {
        seen.clear();
        seenNames.clear();
        for (int i = 0; i < persons.size(); i++) {
            TmdbPerson.Item p = persons.get(i);
            seen.put(p.id, Integer.valueOf(i));
            String key = personNameKey(p);
            if (!key.isEmpty() && !seenNames.containsKey(key)) {
                seenNames.put(key, Integer.valueOf(i));
            }
        }
    }

    /**
     * 别名兜底：候选无头像，且其 name/originalName/enName 任一归一化值与已保留条目任一归一化名相交
     * → 判为同名低质占位。两侧主名（name）归一化值均非空且不同时，须有代表作交集或相同部门
     * （均非空）才判冲突，避免「有头像 John Smith」与「无头像 张三(enName=John Smith)」误合并。
     */
    private static boolean aliasConflict(TmdbPerson.Item kept, TmdbPerson.Item candidate) {
        if (kept == null || candidate == null || !TextUtils.isEmpty(candidate.profilePath)) return false;
        String keptMain = PinText.norm(kept.name);
        String candMain = PinText.norm(candidate.name);
        if (!keptMain.isEmpty() && !candMain.isEmpty() && !keptMain.equals(candMain)
                && !sharesKnownForOrDepartment(kept, candidate)) {
            return false;
        }
        String[] keptNames = {kept.name, kept.enName, kept.originalName};
        String[] candNames = {candidate.name, candidate.enName, candidate.originalName};
        for (String k : keptNames) {
            String nk = PinText.norm(k);
            if (nk.isEmpty()) continue;
            for (String c : candNames) {
                if (nk.equals(PinText.norm(c))) return true;
            }
        }
        return false;
    }

    /** 主名不同时的交叉校验：代表作有交集，或 knownForDepartment 非空且相等。 */
    private static boolean sharesKnownForOrDepartment(TmdbPerson.Item a, TmdbPerson.Item b) {
        String da = PinText.norm(a.knownForDepartment);
        String db = PinText.norm(b.knownForDepartment);
        if (!da.isEmpty() && da.equals(db)) return true;
        if (a.knownFor == null || b.knownFor == null) return false;
        for (String ka : a.knownFor) {
            String na = PinText.norm(ka);
            if (na.isEmpty()) continue;
            for (String kb : b.knownFor) {
                if (na.equals(PinText.norm(kb))) return true;
            }
        }
        return false;
    }

    /** 在已打分影人列表中查找与 candidate 存在同名低质占位冲突的条目下标（无则 -1）。 */
    private static int aliasConflictIndex(List<Scored<TmdbPerson.Item>> scored, TmdbPerson.Item candidate) {
        if (scored == null || candidate == null) return -1;
        for (int i = 0; i < scored.size(); i++) {
            TmdbPerson.Item other = scored.get(i).value;
            if (other == null || other.id == candidate.id) continue;
            if (aliasConflict(other, candidate) || aliasConflict(candidate, other)) return i;
        }
        return -1;
    }

    /** 在已去重影人列表中查找与 candidate 存在同名低质占位冲突的条目下标（无则 -1）。 */
    private static int aliasConflictIndexPlain(List<TmdbPerson.Item> persons, TmdbPerson.Item candidate) {
        if (persons == null || candidate == null) return -1;
        for (int i = 0; i < persons.size(); i++) {
            TmdbPerson.Item other = persons.get(i);
            if (other == null || other.id == candidate.id) continue;
            if (aliasConflict(other, candidate) || aliasConflict(candidate, other)) return i;
        }
        return -1;
    }

    private static int completenessOf(TmdbVideoItem v) {
        if (v == null) return 0;
        int c = 0;
        if (!TextUtils.isEmpty(v.title)) c += 4;
        if (!TextUtils.isEmpty(v.originalTitle)) c += 1;
        if (!TextUtils.isEmpty(v.posterPath)) c += 4;
        if (!TextUtils.isEmpty(v.backdropPath)) c += 1;
        if (!TextUtils.isEmpty(v.overview)) c += 2;
        if (v.year > 0) c += 1;
        if (v.voteCount > 0) c += 1;
        if (v.episodeCount > 0) c += 1;
        if (v.seasonEnriched) c += 2;
        return c;
    }

    private static int personCompleteness(TmdbPerson.Item p) {
        if (p == null) return 0;
        int c = 0;
        if (!TextUtils.isEmpty(p.name)) c += 4;
        if (!TextUtils.isEmpty(p.profilePath)) c += 4;
        if (p.knownFor != null && !p.knownFor.isEmpty()) c += 2;
        if (!TextUtils.isEmpty(p.knownForDepartment)) c += 1;
        return c;
    }

    /**
     * 终检去重（不排序、不按片名去重、不跨不同 tmdbId 合并翻拍版）：
     * 影人按 {@code id + 主名 + 低质别名兜底} 去重（同名不同 id 一律只留一条，有头像 / 信息完整 /
     * popularity 优先），影视按 {@code mediaType + ":" + tmdbId}，同 key 只保留一条且
     * <b>放在该 key 首次出现的位置</b>（同 key 内择信息更完整者）；随后按去重后的 videos 重建 movies/tvs。
     * 供阶段2合并与季富化后调用，补齐跨阶段/改写后的漏检。
     */
    public static TmdbSearchResult finalDedupe(TmdbSearchResult result) {
        if (result == null) return null;
        if (result.persons != null) {
            List<TmdbPerson.Item> persons = new ArrayList<TmdbPerson.Item>();
            LinkedHashMap<Long, Integer> seen = new LinkedHashMap<Long, Integer>();
            LinkedHashMap<String, Integer> seenNames = new LinkedHashMap<String, Integer>();
            for (TmdbPerson.Item p : result.persons) {
                if (p == null || p.id <= 0) continue;
                String key = personNameKey(p);
                Integer idx = seen.get(p.id);
                if (idx == null && !key.isEmpty()) idx = seenNames.get(key);
                if (idx == null || idx.intValue() < 0) {
                    idx = Integer.valueOf(aliasConflictIndexPlain(persons, p));
                }
                if (idx == null || idx.intValue() < 0) {
                    int pos = persons.size();
                    seen.put(p.id, pos);
                    if (!key.isEmpty()) seenNames.put(key, pos);
                    persons.add(p);
                } else if (betterPersonForSameSlot(p, persons.get(idx.intValue()))) {
                    persons.set(idx.intValue(), p);
                    rebuildPersonIndexPlain(persons, seen, seenNames);
                }
            }
            result.persons = persons;
        }
        if (result.videos != null) {
            List<TmdbVideoItem> videos = new ArrayList<TmdbVideoItem>();
            LinkedHashMap<String, Integer> seen = new LinkedHashMap<String, Integer>();
            for (TmdbVideoItem v : result.videos) {
                if (v == null || v.tmdbId <= 0) continue;
                String key = v.mediaType + ":" + v.tmdbId;
                Integer idx = seen.get(key);
                if (idx == null) {
                    seen.put(key, videos.size());
                    videos.add(v);
                } else if (completenessOf(v) > completenessOf(videos.get(idx.intValue()))) {
                    videos.set(idx.intValue(), v);
                }
            }
            result.videos = videos;
            result.movies = new ArrayList<TmdbVideoItem>();
            result.tvs = new ArrayList<TmdbVideoItem>();
            for (TmdbVideoItem v : videos) {
                if (v.isTv()) result.tvs.add(v);
                else result.movies.add(v);
            }
        }
        return result;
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

    /**
     * v3.1.22：严格包含打分（影视、影人同口径：结果名称归一化后必须包含关键字归一化串）。
     * 精确 100 &gt; 前缀 80 &gt; 包含 60；0 表示不匹配，直接剔除。
     */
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
            } else if (n.contains(qNorm)) {
                s = 60;
            } else {
                s = 0;
            }
            if (s > best) best = s;
            if (best == 100) return 100;
        }
        return best;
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
        v.backdropPath = PinText.jsonStr(o, "backdrop_path");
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
