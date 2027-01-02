package com.github.tvbox.osc.pin.meta;

import android.os.SystemClock;
import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.pin.local.LocalLibrary;
import com.github.tvbox.osc.pin.local.LocalWork;
import com.github.tvbox.osc.pin.local.TmdbGenreZh;
import com.github.tvbox.osc.pin.person.TmdbPersonClient;
import com.github.tvbox.osc.pin.search.TmdbSearchRepository;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.pin.tmdb.TmdbMeta;
import com.github.tvbox.osc.pin.tmdb.TmdbPersonRef;
import com.github.tvbox.osc.pin.tmdb.TmdbSeasonBrief;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * v3.1.1 元数据解析（两段式，无手动按钮）：
 * <pre>
 * ① 本地库命中（pinId，或片名+年份）→ 立即回调（题材/评分/标题/海报，不等网络）
 * ② 命中后若 TMDB 可用 → 按 tmdbId 或 标题+年份 查 TMDB，用官方 genres（中文）整体覆盖，
 *    并覆盖 backdrop/overview/导演/主演/英文名 → 第二次回调（{@code origin=TMDB}）
 * ③ 库外影片（本地未命中）→ TMDB 实时取 → 再退 seed 原接口字段
 * </pre>
 * 回调在主线程，可被调用 1~2 次（单调变好）；首次回调受 8s 预算约束，第二次不再受超时约束。
 * 运行时不再调用片库后端 {@code /v1/movies/{id}} / {@code /v1/search}（片库地址仅保留兜底配置）。
 */
public final class MetaResolver {

    public interface Callback {
        void onMeta(WorkMeta meta);
    }

    /** v3.1.9：元数据解析全部结束（含 TMDB 二次覆盖尝试完成或超时兜底）后的完成通知。 */
    public interface Done {
        void onDone();
    }

    private static final long BUDGET_MS = 8000L;
    private static final int MAX_TMDB_SEARCHES = 4;
    /** v3.1.3 审查 I2：TMDB 多候选查询整体墙钟预算（到点停止发起新查询，避免占满 IO 线程）。 */
    private static final long TMDB_FETCH_BUDGET_MS = 6000L;

    private MetaResolver() {
    }

    public static String norm(String s) {
        return com.github.tvbox.osc.pin.PinText.norm(s);
    }

    public static void resolve(final WorkMeta seed, final Callback cb) {
        resolve(seed, cb, null);
    }

    public static void resolve(final WorkMeta seed, final Callback cb, final Done done) {
        final WorkMeta base = seed == null ? new WorkMeta() : seed.copy();
        final WorkMeta fallback = base.copy();
        fallback.origin = WorkMeta.ORIGIN_LOCAL;
        final AtomicBoolean delivered = new AtomicBoolean(false);
        final AtomicBoolean doneFired = new AtomicBoolean(false);
        final Runnable finish = new Runnable() {
            @Override
            public void run() {
                if (doneFired.compareAndSet(false, true) && done != null) done.onDone();
            }
        };
        final Runnable timeout = new Runnable() {
            @Override
            public void run() {
                deliverOnce(fallback, cb, delivered);
                // 排在兜底 onMeta 之后执行，保证页面先拿到 meta 再收到解析结束通知
                PinConfig.MAIN.post(finish);
            }
        };
        PinConfig.MAIN.postDelayed(timeout, BUDGET_MS);
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    resolveBlocking(base, cb, delivered);
                } catch (Throwable th) {
                    deliverOnce(fallback, cb, delivered);
                } finally {
                    PinConfig.MAIN.removeCallbacks(timeout);
                    PinConfig.MAIN.post(finish);
                }
            }
        });
    }

    private static void deliverOnce(final WorkMeta meta, final Callback cb, final AtomicBoolean delivered) {
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (!delivered.compareAndSet(false, true)) return;
                if (cb != null) cb.onMeta(meta);
            }
        });
    }

    private static void deliverAgain(final WorkMeta meta, final Callback cb) {
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (cb != null) cb.onMeta(meta);
            }
        });
    }

    // ---------------- 状态机 ----------------

    private static void resolveBlocking(final WorkMeta seed, final Callback cb, final AtomicBoolean delivered) {
        // v3.1.25 A1 身份锁定：tmdbId > 0 时禁止任何按名称查库，只按 (tmdbId, mediaType) 补 pinId/评分
        final boolean idLocked = seed.tmdbId > 0;
        String resolvedType = normalizeMediaType(seed.mediaType);
        if (resolvedType.isEmpty()) resolvedType = WorkMeta.mediaTypeOfWorkType(seed.workType);
        final String mediaType = resolvedType;
        LocalWork lw = null;
        try {
            if (idLocked) {
                if (!TextUtils.isEmpty(mediaType)) {
                    lw = LocalLibrary.findByTmdbId(seed.tmdbId, mediaType);
                } else {
                    lw = LocalLibrary.findByTmdbId(seed.tmdbId, "movie");
                    if (lw == null) lw = LocalLibrary.findByTmdbId(seed.tmdbId, "tv");
                }
                if (lw != null && (lw.tmdbId != seed.tmdbId
                        || (!TextUtils.isEmpty(mediaType) && !mediaType.equals(mediaTypeOfLocal(lw))))) {
                    lw = null;
                }
            } else {
                // ① 无 id 入口：本地库严格命中（年份≤1 / 媒体类型一致 / 原名归一相等 / 唯一最优）
                if (seed.pinId != 0) lw = LocalLibrary.byId(seed.pinId);
                if (lw == null && (!TextUtils.isEmpty(seed.title) || !TextUtils.isEmpty(seed.titleOrig))) {
                    lw = LocalLibrary.findByTitle(seed.title, seed.titleOrig, seed.year, mediaType);
                    // v3.1.1 审查 I1：按片名命中时若 seed 已有明确类型且与本地行冲突（同名片误配，如「小丑」），
                    // 视为未命中 —— 以 seed/TMDB 类型为准，宁可不命中也不要张冠李戴。
                    if (lw != null && !TextUtils.isEmpty(seed.workType)
                            && !seed.workType.equals(lw.channelLiteral())) {
                        lw = null;
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        if (lw != null) {
            WorkMeta meta = fromLocal(lw, seed);
            deliverOnce(meta, cb, delivered);
            // ② TMDB 二次覆盖（idLocked 时 fetchTmdb 严格按 seed.tmdbId + mediaType，失败静默忽略）
            if (TmdbClient.available()) {
                TmdbMeta t = fetchTmdb(meta);
                // v3.1.26 S1：本地库严格命中后 meta 已携带权威身份，按 meta 复核（非原始 seed）
                if (t != null && identityMatches(meta, t)) {
                    WorkMeta refined = meta.copy();
                    // v3.1.3：TMDB 为主，标题/简介/类型/导演/主演/题材/年份/海报/backdrop 全覆盖
                    mergeTmdb(refined, t, true);
                    refined.origin = WorkMeta.ORIGIN_TMDB;
                    refined.tmdbRefined = true;
                    deliverAgain(refined, cb);
                }
            }
            return;
        }

        // ③ 库外影片 / 本地无可靠命中：TMDB 实时元数据（idLocked 时只按 id 取详情，不按名称降级）
        if (TmdbClient.available()) {
            TmdbLookup lookup = lookupTmdb(seed);
            if (lookup.exact != null && identityMatches(seed, lookup.exact)) {
                deliverOnce(fromTmdb(lookup.exact, seed), cb, delivered);
                return;
            }
            // v3.1.26 S1：身份复核不通过但同名（如 1960 老片在 TMDB 无对应年份条目），
            // 仅补简介/演职员/题材/评分/backdrop 等非身份字段，保留 seed 自身标题/年份/海报与 ORIGIN_LOCAL
            if (lookup.sameTitle != null && seed.tmdbId <= 0 && titleExact(seed, lookup.sameTitle)) {
                WorkMeta enriched = seed.copy();
                enriched.origin = WorkMeta.ORIGIN_LOCAL;
                mergeNonIdentity(enriched, lookup.sameTitle);
                deliverOnce(enriched, cb, delivered);
                return;
            }
        }
        // ④ 原接口字段（TMDB 失败直接按 seed 自身字段渲染，不降级为按名称查库）
        WorkMeta local = seed.copy();
        local.origin = WorkMeta.ORIGIN_LOCAL;
        deliverOnce(local, cb, delivered);
    }

    private static String normalizeMediaType(String raw) {
        return "tv".equals(raw) ? "tv" : ("movie".equals(raw) ? "movie" : "");
    }

    private static String mediaTypeOfLocal(LocalWork w) {
        return w.isMovie() ? "movie" : "tv";
    }

    /**
     * v3.1.25 修订：身份锁定时复核 TMDB 返回结果的 id 与媒体类型。
     * movie/tv 是独立 ID 命名空间（约 392 个同号冲突），复核不过则拒绝该结果，保留 seed 字段渲染。
     * <p>v3.1.26：无 id 且 seed 年份已知时追加年份硬复核 —— TMDB 结果必须满足
     * {@code |t.year - seed.year| <= 1}，含 {@code year=0} 兜底重搜的结果，防止同名翻拍
     * （如「十一罗汉」1960 vs 2001）被高热度版本覆盖 tmdbId/year/title/overview；
     * 无 id 且无年份时不允许凭 TMDB 搜索结果建立身份，只走 {@link #mergeNonIdentity} 补非身份字段。</p>
     */
    private static boolean identityMatches(WorkMeta seed, TmdbMeta t) {
        if (seed == null || t == null) return false;
        if (seed.tmdbId > 0 && t.tmdbId != seed.tmdbId) return false;
        String mt = normalizeMediaType(seed.mediaType);
        if ("tv".equals(mt) && t.isMovie()) return false;
        if ("movie".equals(mt) && !t.isMovie()) return false;
        if (seed.tmdbId <= 0) {
            if (seed.year <= 0) return false;
            if (t.year <= 0 || Math.abs(t.year - seed.year) > 1) return false;
        }
        return true;
    }

    /** v3.1.26 S1：双方归一标题/原名精确相等（用于仅补非身份字段的前置校验）。 */
    private static boolean titleExact(WorkMeta m, TmdbMeta t) {
        if (m == null || t == null) return false;
        String[] want = {norm(m.title), norm(m.titleOrig)};
        String[] got = {norm(t.titleZh), norm(t.titleEn), norm(t.originalTitle)};
        for (String a : want) {
            if (a.isEmpty()) continue;
            for (String b : got) {
                if (!b.isEmpty() && a.equals(b)) return true;
            }
        }
        return false;
    }

    /**
     * v3.1.26 S1：只补非身份字段 —— overview、演职员（director/cast/writers 及人物引用）、
     * genres、voteAvg（评分）、backdrop、runtime、countries。
     * <b>绝不写入</b> tmdbId / title / titleOrig / year / poster / posterHd / mediaType / origin，
     * 由调用方保持 {@code ORIGIN_LOCAL}，渲染 seed 自身标题/年份/海报 + TMDB 简介与演职员。
     */
    private static void mergeNonIdentity(WorkMeta m, TmdbMeta t) {
        if (m == null || t == null) return;
        String overview = t.pickOverview("");
        if (!TextUtils.isEmpty(overview)) m.overview = overview;
        if (t.genres != null && !t.genres.isEmpty()) {
            List<String> zh = TmdbGenreZh.normalize(t.genres);
            if (!zh.isEmpty()) m.genres = zh;
        }
        // v3.1.30：与 WD_BACKDROP 统一 w500 口径
        String backdrop = PosterResolver.normalizePath(t.backdropUrl());
        if (!TextUtils.isEmpty(backdrop)) m.backdrop = backdrop;
        if (t.runtime > 0) m.runtime = t.runtime;
        if (t.directors != null && !t.directors.isEmpty()) m.directors = new ArrayList<>(t.directors);
        if (t.cast != null && !t.cast.isEmpty()) m.cast = new ArrayList<>(t.cast);
        if (t.directorRefs != null && !t.directorRefs.isEmpty()) {
            m.directorPersons = new ArrayList<>(t.directorRefs);
        }
        if (t.castRefs != null && !t.castRefs.isEmpty()) {
            m.castPersons = new ArrayList<>(t.castRefs);
        }
        if (t.writerRefs != null && !t.writerRefs.isEmpty()) {
            m.writerPersons = new ArrayList<>(t.writerRefs);
            List<String> names = new ArrayList<>();
            for (TmdbPersonRef r : t.writerRefs) {
                if (r != null && !TextUtils.isEmpty(r.name) && !names.contains(r.name)) names.add(r.name);
            }
            m.writers = names;
        }
        if (t.countries != null && !t.countries.isEmpty()) m.countries = new ArrayList<>(t.countries);
        if (t.voteAvg > 0) {
            m.score = t.voteAvg;
            m.scoreLabel = "TMDB 评分";
        }
        if (t.seasons != null && !t.seasons.isEmpty()) m.seasons = copySeasons(t.seasons);
        m.tmdbRefined = false;
    }

    private static List<TmdbSeasonBrief> copySeasons(List<TmdbSeasonBrief> src) {
        List<TmdbSeasonBrief> out = new ArrayList<>();
        if (src == null) return out;
        for (TmdbSeasonBrief s : src) {
            if (s != null) out.add(s.copy());
        }
        return out;
    }

    /** v3.1.26 S1：exact 为通过身份复核的结果；sameTitle 为仅同名但身份不符的候选（只补非身份字段）。 */
    private static final class TmdbLookup {
        TmdbMeta exact;
        TmdbMeta sameTitle;
    }

    /**
     * 按类型顺序尝试 TMDB。
     * <p>v3.1.3 审查 I2：按媒体类型分配查询配额 —— 未知类型 movie/tv 各 2 次（保证两类端点都能轮到，
     * 不再被 movie 的 2 候选 × 2 年份吃光 4 次）；已知类型主端点优先 3 次 + 另一端点 1 次兜底
     * （审查 O-META-01：源站错标类型时仍有一次纠偏机会）；整体受 {@link #TMDB_FETCH_BUDGET_MS} 墙钟预算约束，
     * 超时立即停止发起新查询并返回 null（由调用方按序回退本地/seed）。</p>
     *
     * <p>v3.1.25：{@code tmdbId > 0} 且 {@code mediaType} 已知时严格只请求对应 movie/tv 端点；
     * 仅 {@code mediaType} 未知时保留兼容兜底，但每个返回结果必须经 {@link #identityMatches} 复核
     * （id 相等且已知 mediaType 与 t.isMovie() 一致），避免约 392 个 movie/tv 同号 id 冲突串页。</p>
     */
    private static TmdbMeta fetchTmdb(WorkMeta m) {
        return lookupTmdb(m).exact;
    }

    /** v3.1.26 S1：带年份检索优先，year=0 兜底结果同样须经 identityMatches 才可作为身份来源。 */
    private static TmdbLookup lookupTmdb(WorkMeta m) {
        TmdbLookup out = new TmdbLookup();
        if (m == null) return out;
        boolean known = m.hasWorkType();
        boolean primaryTv = known && !m.isMovie();
        // 已知类型：主端点优先，另一端点最后兜底；未知类型：先 movie 后 tv
        boolean[] tvOrder = known
                ? new boolean[]{primaryTv, !primaryTv}
                : new boolean[]{false, true};
        if (m.tmdbId > 0) {
            String mt = normalizeMediaType(m.mediaType);
            boolean[] idOrder;
            if ("tv".equals(mt)) idOrder = new boolean[]{true};
            else if ("movie".equals(mt)) idOrder = new boolean[]{false};
            else idOrder = tvOrder;
            for (boolean tv : idOrder) {
                try {
                    TmdbMeta t = TmdbClient.fetchById(m.tmdbId, tv);
                    if (t != null && identityMatches(m, t)) {
                        out.exact = t;
                        return out;
                    }
                } catch (PinException ignored) {
                } catch (Throwable ignored) {
                }
            }
            return out;
        }
        List<String> queries = buildTmdbQueries(m);
        if (queries.isEmpty()) return out;
        int[] years = m.year > 0 ? new int[]{m.year, 0} : new int[]{0};
        int[] quotas = known ? new int[]{3, 1} : new int[]{2, 2};
        int searches = 0;
        long deadline = SystemClock.uptimeMillis() + TMDB_FETCH_BUDGET_MS;
        for (int ti = 0; ti < tvOrder.length; ti++) {
            boolean tv = tvOrder[ti];
            int used = 0;
            for (String q : queries) {
                for (int year : years) {
                    if (used >= quotas[ti] || searches >= MAX_TMDB_SEARCHES) break;
                    if (SystemClock.uptimeMillis() >= deadline) return out;
                    searches++;
                    used++;
                    try {
                        TmdbMeta t = TmdbClient.searchAndFetchQuery(q, year, tv);
                        if (t == null) continue;
                        if (identityMatches(m, t)) {
                            out.exact = t;
                            return out;
                        }
                        // 身份不符但同名：仅记录为非身份字段候选，绝不覆盖身份
                        if (out.sameTitle == null && titleExact(m, t)) out.sameTitle = t;
                    } catch (PinException ignored) {
                    } catch (Throwable ignored) {
                    }
                }
                if (used >= quotas[ti] || searches >= MAX_TMDB_SEARCHES) break;
            }
        }
        return out;
    }

    /** 候选片名按优先级：clean(titleOrig) → clean(title) → titleOrig → title（norm 去重、非空）。 */
    private static List<String> buildTmdbQueries(WorkMeta m) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        addQuery(out, seen, PinText.cleanTitleForTmdb(m.titleOrig));
        addQuery(out, seen, PinText.cleanTitleForTmdb(m.title));
        addQuery(out, seen, m.titleOrig);
        addQuery(out, seen, m.title);
        return out;
    }

    private static void addQuery(List<String> out, Set<String> seen, String q) {
        String s = PinText.safe(q);
        if (s.isEmpty()) return;
        String n = PinText.norm(s);
        if (n.isEmpty() || !seen.add(n)) return;
        out.add(s);
    }

    private static WorkMeta fromLocal(LocalWork w, WorkMeta seed) {
        WorkMeta m = seed.copy();
        m.origin = WorkMeta.ORIGIN_PIN_LIB;
        m.pinId = w.id;
        if (!m.hasMediaType()) m.mediaType = mediaTypeOfLocal(w);
        if (seed.tmdbId > 0) {
            // v3.1.25 身份锁定：本地库只补 pinId / 本地评分等非标识字段，
            // 禁止覆盖已确定的 tmdbId/title/titleOrig/year/poster/overview
            if (TextUtils.isEmpty(m.workType)) m.workType = w.channelLiteral();
            // TMDB 不可用时用本地题材补齐（仅在 seed 无题材时，不覆写任何身份字段）
            List<String> genres = w.genreNames();
            if (m.genres.isEmpty() && !genres.isEmpty()) m.genres = new ArrayList<>(genres);
            if (w.score > 0) {
                m.score = w.score;
                m.scoreLabel = PinConfig.scoreSourceLabel(m.workType);
            }
            // v3.1.30：身份锁下仅当 seed 无海报时用本地库海报补齐（归一 w500），不覆写已有海报
            if (TextUtils.isEmpty(m.poster) && !TextUtils.isEmpty(w.poster)) {
                m.poster = PosterResolver.normalizePath(w.poster);
                m.posterHd = m.poster;
            }
            m.tmdbRefined = false;
            return m;
        }
        if (w.tmdbId > 0) m.tmdbId = w.tmdbId;
        // v3.1.19：带季条目（season>0）的标题/简介/年份/海报来自 TMDB 季详情，片库是节目级数据，
        // 不得覆盖（否则右栏片源匹配会被冲回无季节目名）
        if (m.season <= 0) {
            if (!TextUtils.isEmpty(w.title)) m.title = w.title;
            if (!TextUtils.isEmpty(w.titleOrig)) m.titleOrig = w.titleOrig;
        }
        if (w.year > 0 && m.season <= 0) m.year = w.year;
        if (!TextUtils.isEmpty(w.poster) && m.season <= 0) {
            // v3.1.30：本地库 w342 全 URL 统一归一 w500，与搜索卡/简介页一致
            m.poster = PosterResolver.normalizePath(w.poster);
            m.posterHd = m.poster;
        }
        // v3.1.1 审查 I1：seed 已有明确类型（如来源接口标注）时不覆盖本地频道，只在空值时补齐；
        // 类型冲突的标题命中已在 resolveBlocking 里被丢弃，这里不会再出现冲突。
        if (TextUtils.isEmpty(m.workType)) m.workType = w.channelLiteral();
        List<String> genres = w.genreNames();
        if (!genres.isEmpty()) m.genres = new ArrayList<>(genres);
        if (w.score > 0) {
            m.score = w.score;
            m.scoreLabel = PinConfig.scoreSourceLabel(m.workType);
        }
        if (TextUtils.isEmpty(m.posterHd) && !TextUtils.isEmpty(m.poster)) {
            m.posterHd = PosterResolver.normalizePath(m.poster);
        }
        m.tmdbRefined = false;
        return m;
    }

    private static WorkMeta fromTmdb(TmdbMeta t, WorkMeta seed) {
        if (!identityMatches(seed, t)) {
            // 身份锁定复核失败：禁止用 t.tmdbId 覆写 seed.tmdbId，保留 seed 自身字段渲染
            WorkMeta keep = seed.copy();
            keep.origin = WorkMeta.ORIGIN_LOCAL;
            return keep;
        }
        WorkMeta m = seed.copy();
        m.origin = WorkMeta.ORIGIN_TMDB;
        m.tmdbId = t.tmdbId;
        mergeTmdb(m, t, true);
        m.origin = WorkMeta.ORIGIN_TMDB;
        m.tmdbRefined = false;
        return m;
    }

    /**
     * TMDB 数据覆盖到 meta：genres 用官方中文名整体替换；backdrop/overview/导演/主演/英文名覆盖；
     * 海报仅在本地为空（{@code preferTmdbPoster} 为 false 时）或库外影片时取 TMDB；评分保留已有综合分。
     */
    private static void mergeTmdb(WorkMeta m, TmdbMeta t, boolean preferTmdbPoster) {
        if (t.genres != null && !t.genres.isEmpty()) {
            List<String> zh = TmdbGenreZh.normalize(t.genres);
            if (!zh.isEmpty()) m.genres = zh;
        }
        // v3.1.30：与 WD_BACKDROP 统一 w500 口径
        String backdrop = PosterResolver.normalizePath(t.backdropUrl());
        if (!TextUtils.isEmpty(backdrop)) m.backdrop = backdrop;
        // v3.1.19：带季条目（m.season>0）的标题/简介/年份/海报来自 TMDB 季详情，
        // 节目级 TMDB 详情不得覆盖（否则右栏片源匹配会被冲回无季节目名）；其余字段照常合并。
        boolean keepSeason = m.season > 0;
        // v3.1.6：简介仅用 TMDB（zh-CN overview → en-US overview 回退）；不回退原接口/本地 seed 简介
        String overview = t.pickOverview("");
        if (!keepSeason && !TextUtils.isEmpty(overview)) m.overview = overview;
        String title = t.pickTitle(m.title);
        if (!keepSeason && !TextUtils.isEmpty(title)) m.title = title;
        String orig = t.pickOriginalName();
        if (!keepSeason && !TextUtils.isEmpty(orig)) m.titleOrig = orig;
        if (!keepSeason && (preferTmdbPoster || TextUtils.isEmpty(m.poster))) {
            String poster = PosterResolver.normalizePath(t.posterUrl());
            if (!TextUtils.isEmpty(poster)) {
                m.poster = poster;
                m.posterHd = poster;
            }
        }
        // v3.1.30：poster / posterHd 跨字段兜底与尺寸归一（仅海报字段，不改身份）
        if (!TextUtils.isEmpty(m.poster)) {
            m.poster = PosterResolver.normalizePath(m.poster);
            if (TextUtils.isEmpty(m.posterHd)) m.posterHd = m.poster;
        } else if (!TextUtils.isEmpty(m.posterHd)) {
            m.poster = PosterResolver.normalizePath(m.posterHd);
        }
        // v3.1.30：海报字段写回（调用前已由 identityMatches 复核身份，绝不触碰身份锁与缓存 TTL）：
        // 搜索卡内存 LRU / 影人作品内存 LRU / 本地库 poster 空列
        String posterRel = PosterResolver.relativePath(t.posterUrl());
        if (!TextUtils.isEmpty(posterRel)) {
            TmdbSearchRepository.patchPoster(t.tmdbId, t.mediaType, posterRel);
            TmdbPersonClient.patchPoster(t.tmdbId, t.mediaType, posterRel);
            LocalLibrary.updatePosterByTmdbId(t.tmdbId, t.mediaType,
                    PosterResolver.normalizePath(t.posterUrl()));
        }
        if (!keepSeason && t.year > 0) m.year = t.year;
        if (t.runtime > 0) m.runtime = t.runtime;
        if (t.directors != null && !t.directors.isEmpty()) m.directors = new ArrayList<>(t.directors);
        if (t.cast != null && !t.cast.isEmpty()) m.cast = new ArrayList<>(t.cast);
        // v3.1.4：人物引用（带 TMDB id）随 TMDB 元数据整体覆盖，供简介页导演/主演超链接使用
        if (t.directorRefs != null && !t.directorRefs.isEmpty()) {
            m.directorPersons = new ArrayList<>(t.directorRefs);
        }
        if (t.castRefs != null && !t.castRefs.isEmpty()) {
            m.castPersons = new ArrayList<>(t.castRefs);
        }
        // v3.1.23：国别 / 编剧即使带季（keepSeason）也允许合并，不覆盖带季的 title/overview/year/poster
        if (t.countries != null && !t.countries.isEmpty()) {
            m.countries = new ArrayList<>(t.countries);
        }
        if (t.writerRefs != null && !t.writerRefs.isEmpty()) {
            m.writerPersons = new ArrayList<>(t.writerRefs);
            List<String> names = new ArrayList<>();
            for (TmdbPersonRef r : t.writerRefs) {
                if (r != null && !TextUtils.isEmpty(r.name) && !names.contains(r.name)) names.add(r.name);
            }
            m.writers = names;
        }
        if (m.score <= 0 && t.voteAvg > 0) {
            m.score = t.voteAvg;
            m.scoreLabel = "TMDB 评分";
        }
        if (TextUtils.isEmpty(m.workType)) {
            m.workType = t.isMovie() ? PinConfig.CH_MOVIE : PinConfig.CH_SERIES;
        }
        if (!m.hasMediaType()) m.mediaType = t.isMovie() ? "movie" : "tv";
        if (t.seasons != null && !t.seasons.isEmpty()) m.seasons = copySeasons(t.seasons);
        if (m.origin == WorkMeta.ORIGIN_PIN_LIB || m.origin == WorkMeta.ORIGIN_PIN_SEARCH) {
            m.tmdbRefined = true;
        }
    }
}
