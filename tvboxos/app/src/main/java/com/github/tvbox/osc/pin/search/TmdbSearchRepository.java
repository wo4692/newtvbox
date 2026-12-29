package com.github.tvbox.osc.pin.search;

import android.os.SystemClock;
import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.pin.person.TmdbPersonClient;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.util.SeasonTitle;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * v3.1.4 TMDB 直搜仓库：单次 {@code /search/multi} page1 + 内存 LRU（64 项 / 10 分钟）。
 *
 * <p>审查 I2：搜索使用<b>独立单线程</b> daemon executor（{@code tmdb-search}），不再占用共享
 * {@link PinConfig#IO}（3 线程，供 MetaResolver/人物页/详情页/片库使用）；同一 {@code norm(query)}
 * 的在途请求合并（多回调共享一次网络请求），{@link #cancel(String)} 可标记取消并中断工作线程；
 * 线程为 daemon，进程存活期常驻、不阻塞退出。磁盘缓存复用 {@link TmdbClient#getJson(String, String)}
 * （30 天）；网络结果回调统一切主线程（{@link PinConfig#MAIN}）。失败不缓存；空结果只做 30 秒
 * 短 TTL 内存缓存（G7），方便立即重试。</p>
 *
 * <p>v3.1.18：带季查询（第X季 / X季 / S0X / Season X）两阶段——阶段 1 原词直搜并严格按季号过滤；
 * 若阶段 1 无影视结果，阶段 2 用基名再搜一次（{@code allowUnmarked=true}，无季条目只保留 tv），
 * 合并结果并在 {@link TmdbSearchResult#usedBaseFallback} 标记。内存缓存 key 仍为原 query 归一化值，
 * 磁盘缓存由 {@link TmdbClient#searchMulti(String, int)} 的 {@code multi:1:norm(query)} 自动按基名
 * 独立缓存，不会互相污染；阶段 2 前检查 {@code flight.cancelled} 支持在途取消。</p>
 */
public final class TmdbSearchRepository {

    public interface Callback {
        void onResult(TmdbSearchResult result, PinException error);
    }

    private static final int MEM_MAX = 64;
    private static final long MEM_TTL_MS = TimeUnit.MINUTES.toMillis(10);
    /** G7：空结果（含补查仍为空）只用 30s 短 TTL，避免 10 分钟内反复命中空缓存无法立即重试。 */
    private static final long EMPTY_TTL_MS = TimeUnit.SECONDS.toMillis(30);
    /** 成功但三类全空时补查一次 /search/person（治理 multi 偶发漏人），受同一回调/序号约束。 */
    private static final boolean FALLBACK_PERSON_WHEN_EMPTY = true;
    private static final LinkedHashMap<String, CacheEntry> MEM_LRU =
            new LinkedHashMap<String, CacheEntry>(16, 0.75f, true);

    /** I2：独立单线程 daemon，与共享 PinConfig.IO 隔离（常驻进程，不随 Activity 销毁）。 */
    private static final ExecutorService SEARCH_IO = Executors.newSingleThreadExecutor(
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "tmdb-search");
                    t.setDaemon(true);
                    return t;
                }
            });

    private static final Object INFLIGHT_LOCK = new Object();
    /** 在途请求：key = norm(query)+"|multi|1"（合并同 key 回调，供 cancel 定位）。 */
    private static final LinkedHashMap<String, InFlight> INFLIGHT =
            new LinkedHashMap<String, InFlight>();

    private TmdbSearchRepository() {
    }

    private static final class CacheEntry {
        final TmdbSearchResult value;
        final long expireAt;

        CacheEntry(TmdbSearchResult value, long expireAt) {
            this.value = value;
            this.expireAt = expireAt;
        }
    }

    private static final class InFlight {
        final String memKey;
        final ArrayList<Callback> callbacks = new ArrayList<Callback>();
        volatile boolean cancelled;
        volatile Thread thread;

        InFlight(String memKey) {
            this.memKey = memKey;
        }
    }

    /**
     * 异步搜索：命中内存 LRU 直接主线程回调；同 {@code norm(query)} 在途请求合并；否则提交到独立
     * 单线程 {@code tmdb-search} 请求并解析，结果回主线程。
     */
    public static void searchAsync(final String rawQuery, final Callback callback) {
        final String query = PinText.safe(rawQuery);
        if (TextUtils.isEmpty(query) || PinText.norm(query).isEmpty()) {
            post(callback, new TmdbSearchResult(), null);
            return;
        }
        final String memKey = PinText.norm(query) + "|multi|1";
        TmdbSearchResult mem = memGet(memKey);
        if (mem != null) {
            post(callback, mem, null);
            return;
        }
        final InFlight flight;
        synchronized (INFLIGHT_LOCK) {
            InFlight existing = INFLIGHT.get(memKey);
            if (existing != null) {
                if (callback != null) existing.callbacks.add(callback);
                return;
            }
            flight = new InFlight(memKey);
            if (callback != null) flight.callbacks.add(callback);
            INFLIGHT.put(memKey, flight);
            SEARCH_IO.execute(new Runnable() {
                @Override
                public void run() {
                    runFlight(flight, query);
                }
            });
        }
    }

    private static void runFlight(final InFlight flight, final String query) {
        flight.thread = Thread.currentThread();
        // 清理可能残留的中断标记（上一任务被 cancel 时产生）
        Thread.interrupted();
        TmdbSearchResult result = null;
        PinException error = null;
        try {
            if (!flight.cancelled) {
                result = fetchBlocking(query, flight);
            }
        } catch (PinException pe) {
            error = pe;
        } catch (Throwable th) {
            error = new PinException("搜索失败，请稍后重试", false, 0);
        }
        flight.thread = null;
        final List<Callback> callbacks;
        synchronized (INFLIGHT_LOCK) {
            if (INFLIGHT.get(flight.memKey) == flight) {
                INFLIGHT.remove(flight.memKey);
            }
            callbacks = new ArrayList<Callback>(flight.callbacks);
        }
        if (flight.cancelled) return;
        if (result != null && error == null) {
            memPut(flight.memKey, result);
        }
        for (Callback cb : callbacks) {
            post(cb, result, error);
        }
    }

    /**
     * 取消指定 query 的在途请求（Activity 销毁/新搜索替换旧查询时调用）：标记取消并中断工作线程，
     * 回调不再投递；已排队但未开始的任务会在 {@link #runFlight} 入口直接跳过（不堆积网络请求）。
     */
    public static void cancel(String rawQuery) {
        String query = PinText.safe(rawQuery);
        if (query.isEmpty()) return;
        String memKey = PinText.norm(query) + "|multi|1";
        InFlight flight;
        synchronized (INFLIGHT_LOCK) {
            flight = INFLIGHT.remove(memKey);
            if (flight == null) return;
            flight.cancelled = true;
            flight.callbacks.clear();
        }
        Thread t = flight.thread;
        if (t != null && t != Thread.currentThread()) {
            // v3.1.21-FIX：OkHttp 同步 execute() 不响应 interrupt，必须主动 cancel 在途 Call，
            // 否则取消后仍独占单线程 tmdb-search，阻塞后续搜索
            TmdbClient.cancelCall(t);
            try {
                t.interrupt();
            } catch (Throwable ignored) {
            }
        }
    }

    private static TmdbSearchResult fetchBlocking(String query, InFlight flight) throws PinException {
        // v3.1.18：带季查询两阶段搜索
        // 阶段1：原词直搜 + 严格季号过滤（季号一致 + 基名一致）；videos 非空或无季查询 → 直接返回。
        boolean seasonQuery = SeasonTitle.queryHasSeason(query);
        long relaxedDeadline = SystemClock.uptimeMillis() + RELAXED_BUDGET_MS;
        JSONObject json = TmdbClient.searchMulti(query, 1);
        // v3.1.21：无季查询在原词 /search/multi 后做 ≤3 次短超时宽松召回子查询，受总墙钟预算约束
        if (!seasonQuery) {
            return relaxedRecall(query, json, flight, relaxedDeadline);
        }
        TmdbSearchResult result = TmdbSearchParser.parseMulti(json, query);
        if (seasonQuery) {
            result = TmdbSearchParser.filterVideosBySeason(result, query, false);
        }
        boolean stage1HasVideo = result != null && result.videos != null && !result.videos.isEmpty();
        if (!seasonQuery || stage1HasVideo) {
            return fillPersonsIfEmpty(result, query);
        }

        // 阶段2（仅带季且阶段1 videos 为空）：用基名再搜一次，允许无季条目但只保留 tv（裁决①）
        List<String> variants = SeasonTitle.variants(query, 2);
        String base = variants.size() > 1 ? variants.get(1) : null;
        if (TextUtils.isEmpty(base) || base.equals(query)) {
            return fillPersonsIfEmpty(result, query);
        }
        if (flight != null && flight.cancelled) return result;
        TmdbSearchResult baseResult = null;
        try {
            JSONObject baseJson = TmdbClient.searchMulti(base, 1);
            baseResult = TmdbSearchParser.parseMulti(baseJson, base);
            baseResult = TmdbSearchParser.filterVideosBySeason(baseResult, query, true);
        } catch (PinException pe) {
            if (flight != null && flight.cancelled) {
                return null;
            }
            // 阶段2异常（非取消）：降级返回阶段1结果
            baseResult = null;
        } catch (Throwable th) {
            baseResult = null;
        }
        if (baseResult == null) {
            // 阶段2失败：降级返回阶段1结果（可能为空的 videos + 影人）
            return fillPersonsIfEmpty(result, query);
        }
        TmdbSearchResult merged = new TmdbSearchResult();
        merged.query = result == null ? query : result.query;
        merged.persons = (result != null && result.persons != null && !result.persons.isEmpty())
                ? result.persons
                : (baseResult.persons == null ? new ArrayList<TmdbPerson.Item>() : baseResult.persons);
        if (baseResult.videos != null) {
            for (TmdbVideoItem v : baseResult.videos) {
                if (v == null) continue;
                merged.videos.add(v);
                if (v.isTv()) merged.tvs.add(v);
                else merged.movies.add(v);
            }
        }
        // v3.1.19：带季查询的基名回退结果多为「节目级 tv」，统一用 TMDB 季详情富化
        // （季不存在/为空/接口失败 → 丢弃该条目，绝不拿节目级条目冒充）
        enrichSeason(merged, query, flight);
        // v3.1.18-FIX：只有基名回退真的带回影视结果时才标记（仅影人非空不算）
        merged.usedBaseFallback = merged.videos != null && !merged.videos.isEmpty();
        return fillPersonsIfEmpty(merged, query);
    }

    // ---------------- v3.1.21 宽松召回 ----------------

    /** 最多追加 3 次子查询（CJK 双字滑窗 + 首字影人查询）。 */
    private static final int MAX_SUB_QUERIES = 3;
    /** v3.1.21-FIX：无季查询（主查询 + 子查询）总墙钟预算，超时立即停止发起新子查询。 */
    private static final long RELAXED_BUDGET_MS = 12000L;

    private static final class SubQuery {
        final String text;
        final boolean personOnly;

        SubQuery(String text, boolean personOnly) {
            this.text = text;
            this.personOnly = personOnly;
        }
    }

    /**
     * 原词 /search/multi 结果 + 最多 3 次宽松子查询并集去重，按原始查询打分排序并限流。
     * 子查询失败一律静默忽略；{@code flight.cancelled} 时立即中止，绝不让搜索页卡住或报错。
     */
    private static TmdbSearchResult relaxedRecall(String query, JSONObject primaryJson, InFlight flight,
                                                  long deadline) {
        TmdbSearchResult raw = new TmdbSearchResult();
        raw.query = query;
        if (primaryJson != null) TmdbSearchParser.collectMulti(primaryJson, query, raw);
        List<SubQuery> subs = buildSubQueries(query);
        int executed = 0;
        for (SubQuery sub : subs) {
            if (executed >= MAX_SUB_QUERIES) break;
            if (flight != null && flight.cancelled) return null;
            if (SystemClock.uptimeMillis() >= deadline) break;
            executed++;
            try {
                if (sub.personOnly) {
                    List<TmdbPerson.Item> extra = TmdbPersonClient.searchPerson(sub.text, 1, true);
                    if (extra != null && !extra.isEmpty()) {
                        for (TmdbPerson.Item it : extra) {
                            if (it != null && it.id > 0 && !containsPerson(raw, it.id)) {
                                raw.persons.add(it);
                            }
                        }
                    }
                } else {
                    JSONObject sj = TmdbClient.searchMultiFast(sub.text, 1);
                    TmdbSearchParser.collectMulti(sj, query, raw);
                }
            } catch (Throwable ignored) {
                // 子查询失败静默忽略：主查询与已成功的子查询照常展示
            }
            if (flight != null && flight.cancelled) return null;
        }
        return TmdbSearchParser.finalizeMulti(raw, query);
    }

    private static boolean containsPerson(TmdbSearchResult r, long id) {
        if (r == null || r.persons == null) return false;
        for (TmdbPerson.Item p : r.persons) {
            if (p != null && p.id == id) return true;
        }
        return false;
    }

    /** 生成 CJK 双字滑窗（最多 2 个 /search/multi 子查询）+ 首字（仅 /search/person）。 */
    private static List<SubQuery> buildSubQueries(String query) {
        List<SubQuery> out = new ArrayList<SubQuery>();
        String src = PinText.safe(query);
        String origNorm = PinText.norm(src);
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        seen.add(origNorm);
        char firstCjk = 0;
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            if (!isCjk(c)) continue;
            if (firstCjk == 0) firstCjk = c;
            if (i + 1 < src.length() && isCjk(src.charAt(i + 1)) && out.size() < 2) {
                String pair = String.valueOf(c) + src.charAt(i + 1);
                String norm = PinText.norm(pair);
                if (!norm.isEmpty() && seen.add(norm)) out.add(new SubQuery(pair, false));
            }
        }
        if (firstCjk != 0 && seen.add(String.valueOf(firstCjk))) {
            out.add(new SubQuery(String.valueOf(firstCjk), true));
        }
        return out;
    }

    private static boolean isCjk(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF);
    }

    /** v3.1.19：带季查询最多富化的候选条数（命中基名即停，避免无谓请求）。 */
    private static final int MAX_SEASON_ENRICH = 2;
    /** v3.1.19 N1：季富化整体墙钟预算（到点不再发起新的季详情请求，避免搜索被拖长）。 */
    private static final long ENRICH_BUDGET_MS = 6000L;

    /**
     * v3.1.19：带季查询季详情富化。
     *
     * <p>归类口径与 {@link TmdbSearchParser#filterVideosBySeason} 严格一致（v3.1.19-FIX 修正）：
     * <ul>
     *   <li>title / originalTitle <b>任一字段</b>解析出「其它季」（{@code p.hasSeason && p.season != 季号}）
     *       → <b>直接丢弃，不发起季详情请求</b>（防止「第3季」被改写成第4季的张冠李戴）；</li>
     *   <li>带季且季号一致 → 独立季条目，<b>原样保留、不请求季接口</b>；</li>
     *   <li>无季且是 tv → 调 {@link TmdbClient#seasonDetail(long, int)}：成功且 valid → 改写
     *       title（带季标题）/posterPath/overview/year/episodeCount 并标记 {@code seasonNumber/
     *       seasonEnriched/seasonTitle}；该季 404 / 无效 / 网络失败 → <b>丢弃该条目</b>；</li>
     *   <li>无季非 tv（电影）条目、id 非法条目一律丢弃；</li>
     *   <li>同一次查询最多富化 {@link #MAX_SEASON_ENRICH} 条；一旦有一条富化成功（基名已命中），
     *       其余无季候选丢弃；富化总耗时受 {@link #ENRICH_BUDGET_MS} 墙钟预算约束，
     *       {@code flight.cancelled} 时立即停止请求。</li>
     * </ul>
     */
    private static void enrichSeason(TmdbSearchResult merged, String query, InFlight flight) {
        if (merged == null || merged.videos == null || merged.videos.isEmpty()) return;
        SeasonTitle.Parsed q = SeasonTitle.parseQuery(query);
        if (!q.hasSeason) return;
        List<TmdbVideoItem> kept = new ArrayList<TmdbVideoItem>();
        int attempts = 0;
        boolean enriched = false;
        long deadline = SystemClock.uptimeMillis() + ENRICH_BUDGET_MS;
        for (TmdbVideoItem v : merged.videos) {
            if (v == null) continue;
            int cls = classifyForSeason(v, q.season);
            if (cls == SEASON_MARKED) {
                kept.add(v);
                continue;
            }
            // 其它季 / 非 tv / id 非法 → 直接丢弃（绝不发季详情请求）
            if (cls != SEASON_UNMARKED_TV) continue;
            if (flight != null && flight.cancelled) break;
            if (enriched) continue;
            if (attempts >= MAX_SEASON_ENRICH) continue;
            // 富化总时长预算（每条季详情单请求本身已是短超时）
            if (SystemClock.uptimeMillis() >= deadline) continue;
            attempts++;
            try {
                TmdbSeasonInfo info = TmdbSearchParser.parseSeason(
                        TmdbClient.seasonDetail(v.tmdbId, q.season), q.season);
                if (info != null && info.valid) {
                    applySeason(v, info, q);
                    kept.add(v);
                    enriched = true;
                }
            } catch (PinException pe) {
                if (flight != null && flight.cancelled) break;
                // 该季不存在（404）/网络失败 → 丢弃该条目
            } catch (Throwable th) {
                // 解析异常 → 丢弃该条目
            }
        }
        merged.videos = kept;
        merged.tvs = new ArrayList<TmdbVideoItem>();
        merged.movies = new ArrayList<TmdbVideoItem>();
        for (TmdbVideoItem v : kept) {
            if (v.isTv()) merged.tvs.add(v);
            else merged.movies.add(v);
        }
    }

    /** 已带季且季号一致（独立季条目）。 */
    private static final int SEASON_MARKED = 1;
    /** 无季 tv（可季详情富化的候选）。 */
    private static final int SEASON_UNMARKED_TV = 2;
    /** 不匹配：其它季 / 非 tv / id 非法（直接丢弃）。 */
    private static final int SEASON_UNMATCHED = 0;

    /**
     * v3.1.19-FIX：季归类（与 {@code TmdbSearchParser.classifyBySeason} 同口径）。
     * 任一字段解析出「其它季」→ 直接判为不匹配（其它季优先丢弃）；两个字段都无季且是 tv → 需富化。
     */
    private static int classifyForSeason(TmdbVideoItem v, int season) {
        if (v == null || v.tmdbId <= 0) return SEASON_UNMATCHED;
        boolean markedSame = false;
        String[] titles = {v.title, v.originalTitle};
        for (int i = 0; i < titles.length; i++) {
            String t = titles[i];
            if (t == null || t.isEmpty()) continue;
            SeasonTitle.Parsed p = SeasonTitle.parseCandidate(t, true);
            if (p.hasSeason) {
                if (p.season != season) return SEASON_UNMATCHED;
                markedSame = true;
            }
        }
        if (markedSame) return SEASON_MARKED;
        return v.isTv() ? SEASON_UNMARKED_TV : SEASON_UNMATCHED;
    }

    /** 用季详情改写条目：带季标题 + 季海报 + 季简介 + 季播出年 + 集数。 */
    private static void applySeason(TmdbVideoItem v, TmdbSeasonInfo info, SeasonTitle.Parsed q) {
        String programName = v.title;
        String seasonTitle = buildSeasonTitle(programName, info.name, q.season, q.baseNorm);
        v.seasonNumber = q.season;
        v.seasonEnriched = true;
        v.seasonTitle = seasonTitle;
        v.title = seasonTitle;
        if (!TextUtils.isEmpty(info.posterPath)) v.posterPath = info.posterPath;
        if (!TextUtils.isEmpty(info.overview)) v.overview = info.overview;
        if (info.airYear > 0) v.year = info.airYear;
        if (info.episodeCount > 0) v.episodeCount = info.episodeCount;
    }

    /**
     * v3.1.19 拼带季标题：季名形如「第 4 季」时统一成「第4季」，拼成「节目名 第4季」；
     * 季名本身就是完整带季剧名（含节目名）时直接用季名；季名为空时兜底「第N季」。
     *
     * <p>v3.1.19-FIX（L2）：季名非标准（「特别篇」「第4季 上」等）拼出的标题可能丢季号或改基名，
     * 因此拼完回校验 {@code SeasonTitle.parseCandidate(title,true)}：季号必须等于目标季号、
     * 基名必须等于搜索词基名，否则回退「基名 第N季」。</p>
     */
    private static String buildSeasonTitle(String programName, String seasonName, int season,
                                           String baseNorm) {
        String base = programName == null ? "" : programName.trim();
        String suffix = compactSeasonName(seasonName);
        if (TextUtils.isEmpty(suffix)) suffix = "第" + season + "季";
        String candidate;
        if (base.isEmpty()) {
            candidate = suffix;
        } else if (!TextUtils.isEmpty(baseNorm) && PinText.norm(suffix).contains(baseNorm)) {
            // 季名本身已是完整剧名（含节目名）
            candidate = suffix;
        } else {
            candidate = base + " " + suffix;
        }
        if (isSeasonTitleFor(candidate, season, baseNorm)) return candidate;
        String fallback = TextUtils.isEmpty(base) ? ("第" + season + "季") : (base + " 第" + season + "季");
        if (isSeasonTitleFor(fallback, season, baseNorm)) return fallback;
        return candidate;
    }

    /** 带季标题校验：解析出季号一致，且（有基名时）基名与搜索词基名一致。 */
    private static boolean isSeasonTitleFor(String title, int season, String baseNorm) {
        SeasonTitle.Parsed p = SeasonTitle.parseCandidate(title, true);
        if (!p.hasSeason || p.season != season) return false;
        if (TextUtils.isEmpty(baseNorm)) return true;
        return p.baseNorm.equals(baseNorm);
    }

    /** 季名压缩：TMDB 中文季名多为「第 4 季」，去掉中文字符间空格（「Season 4」等英文写法保持原样）。 */
    private static String compactSeasonName(String seasonName) {
        String s = seasonName == null ? "" : seasonName.trim();
        if (s.isEmpty()) return "";
        if (s.matches("^第\\s*\\d{1,3}\\s*季$")) {
            return "第" + s.replaceAll("\\D", "") + "季";
        }
        return s;
    }

    /**
     * multi 偶发漏人：结果三类全空时补一次 {@code /search/person}（同样做过滤/去重/排序），失败静默忽略；
     * 补查结果为空时不写长期缓存（G7 短 TTL 30s）。
     */
    private static TmdbSearchResult fillPersonsIfEmpty(TmdbSearchResult result, String query) {
        if (result == null) return null;
        if (!result.isEmpty() || !FALLBACK_PERSON_WHEN_EMPTY) return result;
        try {
            List<TmdbPerson.Item> extra = TmdbPersonClient.searchPerson(query, 1);
            if (extra != null && !extra.isEmpty()) {
                List<TmdbPerson.Item> filtered = TmdbSearchParser.filterAndSortPersons(query, extra);
                if (!filtered.isEmpty()) result.persons = filtered;
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /**
     * 把请求异常转成可展示给用户的文案（不输出 token/URL，不透出英文原始错误，G2）。
     */
    public static String friendlyMessage(PinException e) {
        if (!TmdbClient.available()) return "未配置 TMDB 凭据，请在设置中填写";
        if (e == null) return "搜索失败，请稍后重试";
        int code = e.httpCode;
        if (code == 429) return "搜索过于频繁，请稍后重试";
        if (code >= 500) return "TMDB 服务异常，请稍后重试";
        if (code == 401 || code == 403) return "TMDB 凭据无效，请检查设置";
        if (code >= 400) return "搜索请求失败（HTTP " + code + "），请检查输入后重试";
        if (e.retryable) return "网络异常，请检查网络后重试";
        return "搜索失败，请稍后重试";
    }

    private static void post(final Callback callback, final TmdbSearchResult result,
                             final PinException error) {
        if (callback == null) return;
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                callback.onResult(result, error);
            }
        });
    }

    private static synchronized TmdbSearchResult memGet(String key) {
        CacheEntry e = MEM_LRU.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() > e.expireAt) {
            MEM_LRU.remove(key);
            return null;
        }
        return e.value;
    }

    private static synchronized void memPut(String key, TmdbSearchResult value) {
        if (MEM_LRU.size() >= MEM_MAX) {
            Map.Entry<String, CacheEntry> oldest = MEM_LRU.entrySet().iterator().next();
            if (oldest != null) MEM_LRU.remove(oldest.getKey());
        }
        long ttl = (value != null && value.isEmpty()) ? EMPTY_TTL_MS : MEM_TTL_MS;
        MEM_LRU.put(key, new CacheEntry(value, System.currentTimeMillis() + ttl));
    }
}
