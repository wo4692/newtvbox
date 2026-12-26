package com.github.tvbox.osc.pin.meta;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.local.LocalLibrary;
import com.github.tvbox.osc.pin.local.LocalWork;
import com.github.tvbox.osc.pin.local.TmdbGenreZh;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.pin.tmdb.TmdbMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * v3.1.1 元数据解析（两段式，无手动按钮）：
 * <pre>
 * ① 本地库命中（pinId，或片名+年份）→ 立即回调（题材/评分/标题/海报，不等网络）
 * ② 命中后若 TMDB 可用 → 按 tmdbId 或 标题+年份 查 TMDB，用官方 genres（中文）整体覆盖，
 *    并覆盖 backdrop/overview/导演/主演/英文名 → 第二次回调（{@code originNote()="元数据来源 片库·TMDB"}）
 * ③ 库外影片（本地未命中）→ TMDB 实时取 → 再退 seed 原接口字段
 * </pre>
 * 回调在主线程，可被调用 1~2 次（单调变好）；首次回调受 8s 预算约束，第二次不再受超时约束。
 * 运行时不再调用片库后端 {@code /v1/movies/{id}} / {@code /v1/search}（片库地址仅保留兜底配置）。
 */
public final class MetaResolver {

    public interface Callback {
        void onMeta(WorkMeta meta);
    }

    private static final long BUDGET_MS = 8000L;

    private MetaResolver() {
    }

    public static String norm(String s) {
        return com.github.tvbox.osc.pin.PinText.norm(s);
    }

    public static void resolve(final WorkMeta seed, final Callback cb) {
        final WorkMeta base = seed == null ? new WorkMeta() : seed.copy();
        final WorkMeta fallback = base.copy();
        fallback.origin = WorkMeta.ORIGIN_LOCAL;
        final AtomicBoolean delivered = new AtomicBoolean(false);
        final Runnable timeout = new Runnable() {
            @Override
            public void run() {
                deliverOnce(fallback, cb, delivered);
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
        // ① 本地库命中
        LocalWork lw = null;
        try {
            if (seed.pinId != 0) lw = LocalLibrary.byId(seed.pinId);
            if (lw == null && (!TextUtils.isEmpty(seed.title) || !TextUtils.isEmpty(seed.titleOrig))) {
                lw = LocalLibrary.findByTitle(seed.title, seed.titleOrig, seed.year);
                // v3.1.1 审查 I1：按片名命中时若 seed 已有明确类型且与本地行冲突（同名片误配，如「小丑」），
                // 视为未命中 —— 以 seed/TMDB 类型为准，宁可不命中也不要张冠李戴。
                if (lw != null && !TextUtils.isEmpty(seed.workType)
                        && !seed.workType.equals(lw.channelLiteral())) {
                    lw = null;
                }
            }
        } catch (Throwable ignored) {
        }

        if (lw != null) {
            WorkMeta meta = fromLocal(lw, seed);
            deliverOnce(meta, cb, delivered);
            // ② TMDB 二次覆盖（失败静默忽略，保留本地 meta）
            if (TmdbClient.available()) {
                TmdbMeta t = fetchTmdb(meta);
                if (t != null) {
                    WorkMeta refined = meta.copy();
                    refined.origin = WorkMeta.ORIGIN_PIN_LIB;
                    mergeTmdb(refined, t, false);
                    deliverAgain(refined, cb);
                }
            }
            return;
        }

        // ③ 库外影片：TMDB 实时元数据
        if (TmdbClient.available()) {
            TmdbMeta t = fetchTmdb(seed);
            if (t != null) {
                deliverOnce(fromTmdb(t, seed), cb, delivered);
                return;
            }
        }
        // ④ 原接口字段
        WorkMeta local = seed.copy();
        local.origin = WorkMeta.ORIGIN_LOCAL;
        deliverOnce(local, cb, delivered);
    }

    /** 按类型顺序尝试 TMDB：已知类型只查对应端点；未知类型先 movie 后 tv。 */
    private static TmdbMeta fetchTmdb(WorkMeta m) {
        if (m == null) return null;
        boolean[] tvOrder;
        if (m.hasWorkType()) {
            tvOrder = new boolean[]{!m.isMovie()};
        } else {
            tvOrder = new boolean[]{false, true};
        }
        for (boolean tv : tvOrder) {
            try {
                TmdbMeta t;
                if (m.tmdbId > 0) {
                    t = TmdbClient.fetchById(m.tmdbId, tv);
                } else {
                    String q = !TextUtils.isEmpty(m.titleOrig) ? m.titleOrig : m.title;
                    if (TextUtils.isEmpty(q)) q = m.title;
                    if (TextUtils.isEmpty(q)) continue;
                    t = TmdbClient.searchAndFetch(q, m.year, tv);
                }
                if (t != null) return t;
            } catch (PinException ignored) {
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static WorkMeta fromLocal(LocalWork w, WorkMeta seed) {
        WorkMeta m = seed.copy();
        m.origin = WorkMeta.ORIGIN_PIN_LIB;
        m.pinId = w.id;
        if (w.tmdbId > 0) m.tmdbId = w.tmdbId;
        if (!TextUtils.isEmpty(w.title)) m.title = w.title;
        if (!TextUtils.isEmpty(w.titleOrig)) m.titleOrig = w.titleOrig;
        if (w.year > 0) m.year = w.year;
        if (!TextUtils.isEmpty(w.poster)) {
            m.poster = w.poster;
            m.posterHd = w.poster;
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
        m.tmdbRefined = false;
        return m;
    }

    private static WorkMeta fromTmdb(TmdbMeta t, WorkMeta seed) {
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
        String backdrop = t.backdropUrl();
        if (!TextUtils.isEmpty(backdrop)) m.backdrop = backdrop;
        String overview = t.pickOverview(m.overview);
        if (!TextUtils.isEmpty(overview)) m.overview = overview;
        String title = t.pickTitle(m.title);
        if (!TextUtils.isEmpty(title)) m.title = title;
        String orig = t.pickOriginalName();
        if (!TextUtils.isEmpty(orig)) m.titleOrig = orig;
        if (preferTmdbPoster || TextUtils.isEmpty(m.poster)) {
            String poster = t.posterUrl();
            if (!TextUtils.isEmpty(poster)) {
                m.poster = poster;
                m.posterHd = poster;
            }
        }
        if (t.year > 0) m.year = t.year;
        if (t.runtime > 0) m.runtime = t.runtime;
        if (t.directors != null && !t.directors.isEmpty()) m.directors = new ArrayList<>(t.directors);
        if (t.cast != null && !t.cast.isEmpty()) m.cast = new ArrayList<>(t.cast);
        if (m.score <= 0 && t.voteAvg > 0) {
            m.score = t.voteAvg;
            m.scoreLabel = "TMDB 评分";
        }
        if (TextUtils.isEmpty(m.workType)) {
            m.workType = t.isMovie() ? PinConfig.CH_MOVIE : PinConfig.CH_SERIES;
        }
        if (m.origin == WorkMeta.ORIGIN_PIN_LIB || m.origin == WorkMeta.ORIGIN_PIN_SEARCH) {
            m.tmdbRefined = true;
        }
    }
}
