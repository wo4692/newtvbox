package com.github.tvbox.osc.pin.tmdb;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.util.MD5;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * TMDB v3 客户端。
 * <ul>
 *   <li>默认基址 {@code https://api.tmdb.org/3}（实测 {@code api.themoviedb.org} 在部分网络不可达），设置页可改</li>
 *   <li>Bearer 鉴权（{@code Authorization: Bearer <token>}），无 token 时回落 {@code api_key} 参数</li>
 *   <li>图片 {@code https://image.tmdb.org/t/p/w780}</li>
 *   <li>{@code language=zh-CN}，中文简介为空自动再取一次 {@code en-US}</li>
 *   <li>电影用 movie，剧集/综艺/动画用 tv</li>
 *   <li>响应缓存 30 天（{@link TmdbCache}），超时 8s，最多 2 次尝试</li>
 * </ul>
 * 注：TMDB 仅做元数据兜底，<b>不因 TMDB 低分做任何过滤</b>。
 */
public final class TmdbClient {

    private static final int MAX_ATTEMPT = 2;
    private static final int TIMEOUT_S = 8;
    /**
     * v3.1.19 N1：季详情（季富化）专用 —— 单次尝试 + 3s 超时。
     * 带季搜索会在主搜索线程里串行调季详情，若沿用 8s×2+800ms 退避最坏 ~34s 才出结果，
     * 会把「搜索中」拖到不可接受，因此季详情走独立的短超时 client 且只尝试一次。
     */
    private static final int SEASON_TIMEOUT_MS = 3000;
    private static final int SEASON_MAX_ATTEMPT = 1;
    /** v3.1.4：/search/multi 仅取第 1 页（低延迟/限流友好，不做翻页）。 */
    public static final int MULTI_MAX_PAGE = 1;
    private static volatile OkHttpClient sClient;
    /** v3.1.19 N1：季详情专用短超时 client（3s，单次尝试），不复用 8s 的常驻 client。 */
    private static volatile OkHttpClient sSeasonClient;
    /** 在途 OkHttp Call 按执行线程登记，供 discover 代际取消/超时主动中断阻塞的 execute()。 */
    private static final ConcurrentHashMap<Thread, Call> ACTIVE_CALLS =
            new ConcurrentHashMap<Thread, Call>();

    /** 主动取消指定线程上的在途 HTTP 请求（不影响其它线程，如搜索链路）。 */
    public static void cancelCall(Thread thread) {
        if (thread == null) return;
        Call call = ACTIVE_CALLS.remove(thread);
        if (call != null) {
            try {
                call.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 主动取消一组线程上的在途 HTTP 请求。 */
    public static void cancelCalls(Collection<Thread> threads) {
        if (threads == null) return;
        for (Thread t : threads) cancelCall(t);
    }

    private TmdbClient() {
    }

    private static OkHttpClient client() {
        OkHttpClient c = sClient;
        if (c == null) {
            synchronized (TmdbClient.class) {
                c = sClient;
                if (c == null) {
                    c = new OkHttpClient.Builder()
                            .connectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
                            .readTimeout(TIMEOUT_S, TimeUnit.SECONDS)
                            .writeTimeout(TIMEOUT_S, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(false)
                            .build();
                    sClient = c;
                }
            }
        }
        return c;
    }

    public static boolean available() {
        if (!PinConfig.tmdbEnabled()) return false;
        return !TextUtils.isEmpty(PinConfig.tmdbToken()) || !TextUtils.isEmpty(PinConfig.tmdbApiKey());
    }

    /**
     * v3.1.4：TMDB 关键词直搜（{@code /search/multi}，单请求同时返回 movie / tv / person）。
     * <p>关键词原样 trim 传入（用户关键词直搜，不做标题清洗）；缓存键为
     * {@code multi:<page>:<norm(query)>}，复用 {@link #getJson(String, String)} 的 Bearer/UA/8s 超时/
     * 2 次尝试与 30 天磁盘缓存。</p>
     */
    public static JSONObject searchMulti(String query, int page) throws PinException {
        if (!available()) throw new PinException("TMDB 未启用", false, 0);
        String q = PinText.safe(query);
        // G6：空串或纯标点/emoji（norm 为空）不发请求（避免 "multi:1:" 空缓存键）
        if (TextUtils.isEmpty(q) || PinText.norm(q).isEmpty()) {
            throw new PinException("搜索词为空", false, 0);
        }
        int p = page < 1 ? 1 : page;
        if (p > MULTI_MAX_PAGE) p = MULTI_MAX_PAGE;
        HttpUrl.Builder url = base("/search/multi");
        url.addQueryParameter("query", q);
        url.addQueryParameter("language", "zh-CN");
        url.addQueryParameter("include_adult", "false");
        url.addQueryParameter("page", String.valueOf(p));
        return getJson(url.build().toString(), "multi:" + p + ":" + PinText.norm(q));
    }

    /**
     * TMDB 官方 discover 查询（{@code /3/discover/movie} 或 {@code /3/discover/tv}）。
     * <p>统一带 {@code language=zh-CN}、{@code include_adult=false}；
     * {@code popularity.desc} 排序跳过 30 天磁盘缓存，避免热度榜单长期不更新；失败不缓存。</p>
     */
    public static JSONObject discover(String path, Map<String, String> params) throws PinException {
        if (!available()) throw new PinException("TMDB 未启用", false, 0);
        HttpUrl.Builder url = base(path);
        StringBuilder rawKey = new StringBuilder("discover:").append(path);
        boolean skipDisk = false;
        if (params != null) {
            for (Map.Entry<String, String> e : params.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (TextUtils.isEmpty(k) || TextUtils.isEmpty(v)) continue;
                url.addQueryParameter(k, v);
                rawKey.append('|').append(k).append('=').append(v);
                if ("sort_by".equals(k) && "popularity.desc".equals(v)) skipDisk = true;
            }
        }
        url.addQueryParameter("language", "zh-CN");
        url.addQueryParameter("include_adult", "false");
        rawKey.append("|language=zh-CN|include_adult=false");
        return getJson(url.build().toString(), skipDisk ? null : rawKey.toString());
    }

    /**
     * v3.1.19：TMDB 季详情（{@code /3/tv/{id}/season/{n}?language=zh-CN}）。
     *
     * <p>带季片名搜索时，{@code /search/multi} 通常只返回「节目级」tv（如「现在就出发」），
     * 需要再用季详情补齐季海报 / 季简介 / 季播出年 / 集数；该季不存在时 TMDB 返回 404，
     * {@link #getJson(String, String)} 会抛 {@link PinException}（non-retryable），由调用方丢弃该条目。</p>
     *
     * <p>缓存键约定 {@code season:<tvId>:<n>:zh-CN}（复用 30 天磁盘缓存 + 失败不缓存）。</p>
     */
    public static JSONObject seasonDetail(long tvId, int season) throws PinException {
        if (!available()) throw new PinException("TMDB 未启用", false, 0);
        if (tvId <= 0) throw new PinException("TMDB id 非法", false, 0);
        if (season <= 0) throw new PinException("TMDB 季号非法", false, 0);
        HttpUrl.Builder url = base("/tv/" + tvId + "/season/" + season);
        url.addQueryParameter("language", "zh-CN");
        // v3.1.19 N1：短超时（3s）+ 单次尝试，避免季富化把带季搜索拖到数十秒
        return getJson(url.build().toString(), "season:" + tvId + ":" + season + ":zh-CN",
                seasonClient(), SEASON_MAX_ATTEMPT);
    }

    /** 季详情专用短超时 client（懒加载，单例）。 */
    private static OkHttpClient seasonClient() {
        OkHttpClient c = sSeasonClient;
        if (c == null) {
            synchronized (TmdbClient.class) {
                c = sSeasonClient;
                if (c == null) {
                    c = new OkHttpClient.Builder()
                            .connectTimeout(SEASON_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                            .readTimeout(SEASON_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                            .writeTimeout(SEASON_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                            .retryOnConnectionFailure(false)
                            .build();
                    sSeasonClient = c;
                }
            }
        }
        return c;
    }

    /** 轻量详情事实：同一次请求同时取 origin_country 与 genres.id，避免重复网络请求。 */
    public static final class DetailFacts {
        public final List<String> originCountry = new ArrayList<>();
        public final List<Integer> genreIds = new ArrayList<>();
    }

    /**
     * 取详情中的 {@code origin_country} 与 {@code genres.id}（轻量请求，只带 {@code language=en-US}、
     * 不带 append_to_response）。
     * <p>/discover/movie 的 results 不含 origin_country，电影国家维度客户端精确校验需逐条补取；
     * {@code genre_ids} 缺失时也可由详情 genres 兜底判定动画；
     * 缓存键 {@code origin-country:<movie|tv>:<id>}，失败不缓存。</p>
     */
    public static DetailFacts detailFacts(long id, boolean movie) throws PinException {
        if (!available()) throw new PinException("TMDB 未启用", false, 0);
        if (id <= 0) throw new PinException("TMDB id 非法", false, 0);
        String path = (movie ? "/movie/" : "/tv/") + id;
        HttpUrl.Builder url = base(path);
        url.addQueryParameter("language", "en-US");
        JSONObject detail = getJson(url.build().toString(),
                "origin-country:" + (movie ? "movie" : "tv") + ":" + id);
        DetailFacts facts = new DetailFacts();
        facts.originCountry.addAll(
                parseOriginCountry(detail == null ? null : detail.optJSONArray("origin_country")));
        facts.genreIds.addAll(
                parseDetailGenreIds(detail == null ? null : detail.optJSONArray("genres")));
        return facts;
    }

    /** 兼容旧调用：仅取详情中的 origin_country；解析失败返回空列表（调用方保守保留）。 */
    public static List<String> originCountry(long id, boolean movie) throws PinException {
        return detailFacts(id, movie).originCountry;
    }

    private static List<Integer> parseDetailGenreIds(JSONArray arr) {
        List<Integer> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject g = arr.optJSONObject(i);
            if (g == null) continue;
            int id = g.optInt("id", 0);
            if (id > 0 && !out.contains(id)) out.add(id);
        }
        return out;
    }

    private static List<String> parseOriginCountry(JSONArray arr) {
        List<String> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String code = arr.optString(i, "");
            if (TextUtils.isEmpty(code)) continue;
            String upper = code.trim().toUpperCase(Locale.ROOT);
            if (!upper.isEmpty() && !out.contains(upper)) out.add(upper);
        }
        return out;
    }

    /**
     * 按片名（+年份）检索并取详情。
     *
     * @param tv true 表示用 /search/tv + /tv/{id}，false 用 movie
     */
    public static TmdbMeta searchAndFetch(String title, int year, boolean tv) throws PinException {
        return searchAndFetchQuery(title, year, tv);
    }

    /**
     * v3.1.3：检索入口（缓存 key 统一使用 {@link PinText#norm(String)} 归一化片名 + 年份 + 类型，
     * 避免源标题带画质/语言后缀时对同一影片重复请求）。
     */
    public static TmdbMeta searchAndFetchQuery(String query, int year, boolean tv) throws PinException {
        if (!available()) throw new PinException("TMDB 未启用", false, 0);
        if (TextUtils.isEmpty(query)) throw new PinException("片名为空", false, 0);
        String path = tv ? "/search/tv" : "/search/movie";
        HttpUrl.Builder url = base(path);
        url.addQueryParameter("query", query);
        url.addQueryParameter("language", "zh-CN");
        url.addQueryParameter("include_adult", "false");
        if (year > 0) url.addQueryParameter(tv ? "first_air_date_year" : "year", String.valueOf(year));
        String cacheKey = "search:" + tv + ":" + year + ":" + PinText.norm(query);
        JSONObject searchJson = getJson(url.build().toString(), cacheKey);
        JSONObject picked = pickBest(searchJson.optJSONArray("results"), query, year, tv);
        if (picked == null) throw new PinException("TMDB 未找到匹配结果", false, 0);
        long id = picked.optLong("id", 0L);
        if (id <= 0) throw new PinException("TMDB 结果缺少 id", false, 0);
        TmdbMeta meta = fetchById(id, tv);
        // 搜索结果的年份/评分兜底（详情缺失时）
        if (meta.year <= 0) meta.year = extractYear(picked, tv);
        if (meta.voteAvg <= 0) meta.voteAvg = picked.optDouble("vote_average", 0d);
        return meta;
    }

    public static TmdbMeta fetchById(long id, boolean tv) throws PinException {
        if (!available()) throw new PinException("TMDB 未启用", false, 0);
        if (id <= 0) throw new PinException("TMDB id 非法", false, 0);
        String path = (tv ? "/tv/" : "/movie/") + id;
        HttpUrl.Builder url = base(path);
        url.addQueryParameter("language", "zh-CN");
        url.addQueryParameter("append_to_response", "credits,translations");
        JSONObject detail = getJson(url.build().toString(), (tv ? "tv:" : "movie:") + id + ":zh-CN");
        TmdbMeta meta = parseDetail(detail, tv, id);

        boolean overviewEmpty = TextUtils.isEmpty(meta.overview);
        boolean seasonOverviewEmpty = hasEmptySeasonOverview(meta);
        if (overviewEmpty) {
            // 中文简介为空 → 自动再取一次 en-US 英文简介（同一次响应顺带补齐季简介）
            try {
                HttpUrl.Builder en = base(path);
                en.addQueryParameter("language", "en-US");
                en.addQueryParameter("append_to_response", "credits,translations");
                JSONObject enJson = getJson(en.build().toString(), (tv ? "tv:" : "movie:") + id + ":en-US");
                String enOverview = PinText.jsonStr(enJson, "overview");
                if (!TextUtils.isEmpty(enOverview)) meta.overviewEn = enOverview;
                String enTitle = PinText.jsonStr(enJson, tv ? "name" : "title");
                if (TextUtils.isEmpty(meta.titleEn)) meta.titleEn = enTitle;
                if (tv && seasonOverviewEmpty) patchSeasonOverviewsEn(meta, enJson);
            } catch (PinException ignored) {
            }
        } else if (tv && seasonOverviewEmpty) {
            // 节目级简介已有但任一季简介为空 → 一次批量 en-US 请求补齐（3s 单次尝试，0 逐季请求）
            try {
                HttpUrl.Builder en = base(path);
                en.addQueryParameter("language", "en-US");
                JSONObject enJson = getJson(en.build().toString(),
                        (tv ? "tv:" : "movie:") + id + ":en-US:seasons",
                        seasonClient(), SEASON_MAX_ATTEMPT);
                patchSeasonOverviewsEn(meta, enJson);
            } catch (PinException ignored) {
            }
        }
        return meta;
    }

    private static boolean hasEmptySeasonOverview(TmdbMeta meta) {
        if (meta == null || meta.seasons == null) return false;
        for (TmdbSeasonBrief s : meta.seasons) {
            if (s != null && TextUtils.isEmpty(s.overview)) return true;
        }
        return false;
    }

    /** 用一次 en-US 详情响应的 seasons[] 补齐中文为空的季简介（不逐季请求）。 */
    private static void patchSeasonOverviewsEn(TmdbMeta meta, JSONObject enJson) {
        if (meta == null || meta.seasons == null || enJson == null) return;
        JSONArray enSeasons = enJson.optJSONArray("seasons");
        if (enSeasons == null || enSeasons.length() == 0) return;
        for (int i = 0; i < enSeasons.length(); i++) {
            JSONObject o = enSeasons.optJSONObject(i);
            if (o == null) continue;
            int no = o.optInt("season_number", -1);
            String enOverview = PinText.jsonStr(o, "overview");
            if (no <= 0 || TextUtils.isEmpty(enOverview)) continue;
            for (TmdbSeasonBrief s : meta.seasons) {
                if (s != null && s.season == no && TextUtils.isEmpty(s.overview)) {
                    s.overview = enOverview;
                }
            }
        }
    }

    // ---------------- 解析 ----------------

    private static TmdbMeta parseDetail(JSONObject o, boolean tv, long fallbackId) {
        TmdbMeta m = new TmdbMeta();
        if (o == null) {
            m.tmdbId = fallbackId;
            m.mediaType = tv ? "tv" : "movie";
            return m;
        }
        m.tmdbId = o.optLong("id", fallbackId);
        m.mediaType = tv ? "tv" : "movie";
        m.titleZh = PinText.jsonStr(o, tv ? "name" : "title");
        m.originalTitle = PinText.jsonStr(o, tv ? "original_name" : "original_title");
        m.overview = PinText.jsonStr(o, "overview");
        m.posterPath = PinText.jsonStr(o, "poster_path");
        m.backdropPath = PinText.jsonStr(o, "backdrop_path");
        m.year = parseYear(PinText.jsonStr(o, tv ? "first_air_date" : "release_date"));
        m.voteAvg = o.optDouble("vote_average", 0d);
        m.voteCount = o.optInt("vote_count", 0);
        if (tv) {
            JSONArray runtimes = o.optJSONArray("episode_run_time");
            if (runtimes != null && runtimes.length() > 0) m.runtime = runtimes.optInt(0, 0);
            if (m.runtime <= 0) m.runtime = o.optInt("runtime", 0);
            m.seasons = parseSeasons(o.optJSONArray("seasons"));
        } else {
            m.runtime = o.optInt("runtime", 0);
        }
        JSONArray genres = o.optJSONArray("genres");
        if (genres != null) {
            for (int i = 0; i < genres.length(); i++) {
                JSONObject g = genres.optJSONObject(i);
                if (g == null) continue;
                int gid = g.optInt("id", 0);
                String rawName = PinText.jsonStr(g, "name");
                // v3.1.1：zh-CN 对 10765/10768/10762 等会返回英文，统一经 TmdbGenreZh 用 id 兜底成中文名
                String name = com.github.tvbox.osc.pin.local.TmdbGenreZh.byId(gid, rawName);
                if (!name.isEmpty() && !m.genres.contains(name)) m.genres.add(name);
            }
        }
        // 英文名（translations.en）
        JSONObject translations = o.optJSONObject("translations");
        if (translations != null) {
            JSONArray list = translations.optJSONArray("translations");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject t = list.optJSONObject(i);
                    if (t == null) continue;
                    String iso = PinText.jsonStr(t, "iso_639_1");
                    if (!"en".equals(iso)) continue;
                    JSONObject data = t.optJSONObject("data");
                    if (data == null) continue;
                    String enTitle = PinText.jsonStr(data, tv ? "name" : "title");
                    if (TextUtils.isEmpty(enTitle)) enTitle = PinText.jsonStr(data, "title");
                    if (!TextUtils.isEmpty(enTitle)) {
                        m.titleEn = enTitle;
                        break;
                    }
                }
            }
        }
        m.countries = TmdbCountryZh.toZhList(
                parseOriginCountry(o.optJSONArray("origin_country")));
        List<String> directors = new ArrayList<>();
        List<TmdbPersonRef> directorRefs = new ArrayList<>();
        List<String> writerNames = new ArrayList<>();
        List<TmdbPersonRef> writerRefs = new ArrayList<>();
        JSONObject credits = o.optJSONObject("credits");
        if (credits != null) {
            JSONArray crew = credits.optJSONArray("crew");
            if (crew != null) {
                for (int i = 0; i < crew.length(); i++) {
                    JSONObject c = crew.optJSONObject(i);
                    if (c == null) continue;
                    String job = PinText.jsonStr(c, "job");
                    String writerJob = writerJob(job);
                    if (writerJob == null && directorRefs.size() < 5
                            && "Director".equalsIgnoreCase(job)) {
                        addPersonRef(directorRefs, directors, c.optLong("id", 0L),
                                PinText.jsonStr(c, "name"), "Director");
                    } else if (writerJob != null && writerRefs.size() < 5) {
                        // v3.1.23：编剧收 Screenplay / Writer（token 精确匹配，排除 Story / Storyboard Artist）
                        addPersonRef(writerRefs, writerNames, c.optLong("id", 0L),
                                PinText.jsonStr(c, "name"), writerJob);
                    }
                }
            }
        }
        m.writerRefs = writerRefs;
        if (directorRefs.isEmpty() && tv) {
            // 审查 Q6：剧集的 created_by 兜底不依赖 credits 是否存在
            JSONArray createdBy = o.optJSONArray("created_by");
            if (createdBy != null) {
                for (int i = 0; i < createdBy.length() && directorRefs.size() < 5; i++) {
                    JSONObject c = createdBy.optJSONObject(i);
                    if (c == null) continue;
                    addPersonRef(directorRefs, directors, c.optLong("id", 0L),
                            PinText.jsonStr(c, "name"), "Creator");
                }
            }
        }
        m.directors = directors;
        m.directorRefs = directorRefs;
        if (credits != null) {
            JSONArray cast = credits.optJSONArray("cast");
            List<String> castNames = new ArrayList<>();
            List<TmdbPersonRef> castRefs = new ArrayList<>();
            if (cast != null) {
                for (int i = 0; i < cast.length() && castRefs.size() < 8; i++) {
                    JSONObject c = cast.optJSONObject(i);
                    if (c == null) continue;
                    addPersonRef(castRefs, castNames, c.optLong("id", 0L),
                            PinText.jsonStr(c, "name"), "Actor");
                }
            }
            m.cast = castNames;
            m.castRefs = castRefs;
        }
        return m;
    }

    /** 解析 /3/tv/{id} 的 seasons[]（一次请求，不逐季请求）。 */
    private static List<TmdbSeasonBrief> parseSeasons(JSONArray arr) {
        List<TmdbSeasonBrief> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            int no = o.optInt("season_number", -1);
            if (no < 0) continue;
            TmdbSeasonBrief s = new TmdbSeasonBrief();
            s.season = no;
            s.name = PinText.jsonStr(o, "name");
            String airDate = PinText.jsonStr(o, "air_date");
            s.airDate = airDate;
            s.airYear = parseYear(airDate);
            s.posterPath = PinText.jsonStr(o, "poster_path");
            s.overview = PinText.jsonStr(o, "overview");
            s.episodeCount = o.optInt("episode_count", 0);
            out.add(s);
        }
        return out;
    }

    /**
     * 追加人物引用与姓名（v3.1.4）：同 id 或同名去重，空名跳过；数量上限由调用方循环条件控制。
     */
    /** v3.1.23-FIX：兼容 TMDB 逗号/斜杠/分号合并写法，仅按 token 精确匹配 Screenplay / Writer。 */
    private static String writerJob(String job) {
        if (TextUtils.isEmpty(job)) return null;
        String[] tokens = job.split("[,/;]");
        for (String raw : tokens) {
            String t = raw == null ? "" : raw.trim();
            if ("Screenplay".equalsIgnoreCase(t) || "Writer".equalsIgnoreCase(t)) return t;
        }
        return null;
    }

    private static void addPersonRef(List<TmdbPersonRef> refs, List<String> names,
                                     long id, String name, String role) {
        if (TextUtils.isEmpty(name)) return;
        if (names.contains(name)) return;
        if (id > 0) {
            for (TmdbPersonRef r : refs) {
                if (r != null && r.id == id) return;
            }
        }
        refs.add(new TmdbPersonRef(id, name, role));
        names.add(name);
    }

    /**
     * 从 TMDB 搜索结果里选同一部片（审查 S4/Q3 标题硬门槛）。
     * <p>目标片名归一后为空 → 直接 null；标题（中文名/原文名）完全不匹配 → 跳过；
     * 无任何标题命中时返回 null（不再"随便拿第一条"）。同分时优先年份差更小者。</p>
     */
    private static JSONObject pickBest(JSONArray results, String title, int year, boolean tv) {
        if (results == null || results.length() == 0) return null;
        String target = PinText.norm(title);
        if (target.isEmpty()) return null;
        JSONObject best = null;
        int bestScore = Integer.MIN_VALUE;
        int bestYearDiff = Integer.MAX_VALUE;
        for (int i = 0; i < results.length(); i++) {
            JSONObject o = results.optJSONObject(i);
            if (o == null) continue;
            String zh = PinText.norm(PinText.jsonStr(o, tv ? "name" : "title"));
            String orig = PinText.norm(PinText.jsonStr(o, tv ? "original_name" : "original_title"));
            boolean exact = target.equals(zh) || (!orig.isEmpty() && target.equals(orig));
            boolean partial = !exact && (
                    (!zh.isEmpty() && (zh.contains(target) || target.contains(zh)))
                            || (!orig.isEmpty() && (orig.contains(target) || target.contains(orig))));
            if (!exact && !partial) continue; // 标题不匹配：不参与候选
            int score = exact ? 6 : 2;
            int y = extractYear(o, tv);
            int yearDiff = Integer.MAX_VALUE;
            if (year > 0 && y > 0) {
                yearDiff = Math.abs(y - year);
                if (yearDiff == 0) score += 4;
                else if (yearDiff <= 1) score += 1;
            }
            boolean better;
            if (score > bestScore) better = true;
            else if (score == bestScore) better = yearDiff < bestYearDiff;
            else better = false;
            if (better) {
                bestScore = score;
                bestYearDiff = yearDiff;
                best = o;
            }
        }
        return best;
    }

    private static int extractYear(JSONObject o, boolean tv) {
        return parseYear(PinText.jsonStr(o, tv ? "first_air_date" : "release_date"));
    }

    private static int parseYear(String date) {
        if (TextUtils.isEmpty(date) || date.length() < 4) return 0;
        try {
            return Integer.parseInt(date.substring(0, 4));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    // ---------------- 网络 ----------------

    private static HttpUrl.Builder base(String path) throws PinException {
        String base = PinConfig.tmdbBase() + path;
        HttpUrl parsed = HttpUrl.parse(base);
        if (parsed == null) throw new PinException("TMDB 地址不合法", false, 0);
        return parsed.newBuilder();
    }

    /**
     * 审查 I8：缓存 key 纳入 base URL + 凭据摘要，切换 TMDB 地址/密钥后自然不再命中旧缓存。
     */
    private static String cacheScope() {
        String base = PinConfig.tmdbBase();
        String token = PinConfig.tmdbToken();
        String cred = TextUtils.isEmpty(token)
                ? "k:" + PinConfig.tmdbApiKey()
                : "t:" + MD5.string2MD5(token);
        return MD5.string2MD5(base + "|" + cred);
    }

    /** 供 {@code pin.person} 等 TMDB 子客户端复用（Bearer + UA + cacheScope + 30 天缓存）。 */
    public static JSONObject getJson(String url, String rawCacheKey) throws PinException {
        return getJson(url, rawCacheKey, client(), MAX_ATTEMPT);
    }

    /**
     * v3.1.19 N1：可指定 client（超时）与尝试次数的内部实现；既有 {@link #getJson(String, String)}
     * 行为完全不变（默认 client + 2 次尝试）。
     */
    private static JSONObject getJson(String url, String rawCacheKey, OkHttpClient httpClient,
                                      int maxAttempt) throws PinException {
        // rawCacheKey 为 null 表示跳过磁盘缓存（如 popularity.desc 热度排序）
        String cacheKey = rawCacheKey == null ? null : cacheScope() + ":" + rawCacheKey;
        String cached = cacheKey == null ? null : TmdbCache.get(cacheKey);
        if (!TextUtils.isEmpty(cached)) {
            try {
                return new JSONObject(cached);
            } catch (Throwable ignored) {
            }
        }
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) throw new PinException("TMDB 地址不合法", false, 0);
        HttpUrl.Builder builder = parsed.newBuilder();
        String token = PinConfig.tmdbToken();
        if (TextUtils.isEmpty(token)) {
            String apiKey = PinConfig.tmdbApiKey();
            if (!TextUtils.isEmpty(apiKey)) builder.addQueryParameter("api_key", apiKey);
        }
        String finalUrl = builder.build().toString();

        final Thread self = Thread.currentThread();
        PinException last = null;
        int attempts = Math.max(1, maxAttempt);
        for (int attempt = 0; attempt < attempts; attempt++) {
            if (self.isInterrupted()) {
                self.interrupt();
                throw PinException.canceled();
            }
            if (attempt > 0) {
                try {
                    Thread.sleep(800L);
                } catch (InterruptedException e) {
                    self.interrupt();
                    throw PinException.canceled();
                }
            }
            Request.Builder rb = new Request.Builder()
                    .url(finalUrl)
                    .header("Accept", "application/json")
                    .header("User-Agent", PinConfig.UA);
            if (!TextUtils.isEmpty(token)) rb.header("Authorization", "Bearer " + token);
            Call call = httpClient.newCall(rb.build());
            ACTIVE_CALLS.put(self, call);
            Response response = null;
            try {
                response = call.execute();
                int code = response.code();
                String text = response.body() == null ? "" : response.body().string();
                if (code >= 400) {
                    last = new PinException("TMDB HTTP " + code, code == 429 || code >= 500, code);
                    if (!last.retryable) throw last;
                    continue;
                }
                JSONObject json = new JSONObject(text);
                // v3.1.4-R2/G7：搜索类空结果（results 数组存在且长度为 0）不落 30 天磁盘缓存，
                // 仅内存短 TTL(30s) 兜底；非空结果与不含 results 的详情接口（person:detail/fetchById）照常缓存。
                JSONArray results = json.has("results") ? json.optJSONArray("results") : null;
                boolean emptyResults = json.has("results") && results != null && results.length() == 0;
                if (!emptyResults && cacheKey != null) {
                    TmdbCache.put(cacheKey, json.toString());
                }
                return json;
            } catch (IOException ioe) {
                if (call.isCanceled() || self.isInterrupted()) {
                    self.interrupt();
                    throw PinException.canceled();
                }
                last = new PinException("TMDB 网络异常：" + ioe.getMessage(), ioe, true);
            } catch (PinException pe) {
                last = pe;
                if (!pe.retryable) throw pe;
            } catch (Throwable th) {
                last = new PinException("TMDB 解析失败：" + th.getMessage(), false, 0);
                throw last;
            } finally {
                ACTIVE_CALLS.remove(self, call);
                if (response != null) {
                    try {
                        response.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        throw last != null ? last : new PinException("TMDB 请求失败", true, 0);
    }
}
