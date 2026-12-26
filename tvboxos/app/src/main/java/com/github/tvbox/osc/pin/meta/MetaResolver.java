package com.github.tvbox.osc.pin.meta;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinApiService;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.model.PinSearchResult;
import com.github.tvbox.osc.pin.model.PinWork;
import com.github.tvbox.osc.pin.model.PinWorkDetail;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.pin.tmdb.TmdbMeta;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 元数据自动判定状态机（无手动按钮）：
 * <pre>
 * ① seed 立即渲染（不阻塞，首帧不空白）
 * ② pinId &gt; 0  → GET /v1/movies/{id}            → ORIGIN_PIN_LIB
 * ③ 无 pinId 但片名非空 → /v1/search?scope=all 归一化+年份匹配 → 再取详情 → ORIGIN_PIN_SEARCH
 * ④ 仍无 → TMDB（movie / tv）                    → ORIGIN_TMDB
 * ⑤ 仍无 / 失败 / 超时(8s) → seed 原接口字段     → ORIGIN_LOCAL
 * </pre>
 * 整链串行于 {@link PinConfig#IO} 工作线程，回调恒发一次（主线程）。
 */
public final class MetaResolver {

    public interface Callback {
        void onMeta(WorkMeta meta);
    }

    private static final long BUDGET_MS = 8000L;

    private MetaResolver() {
    }

    public static String norm(String s) {
        return PinText.norm(s);
    }

    public static void resolve(final WorkMeta seed, final Callback cb) {
        final WorkMeta local = seed == null ? new WorkMeta() : seed.copy();
        local.origin = WorkMeta.ORIGIN_LOCAL;
        final AtomicBoolean delivered = new AtomicBoolean(false);
        final Runnable timeout = new Runnable() {
            @Override
            public void run() {
                deliverOnce(local, cb, delivered);
            }
        };
        PinConfig.MAIN.postDelayed(timeout, BUDGET_MS);
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                WorkMeta meta = null;
                try {
                    meta = resolveBlocking(seed == null ? new WorkMeta() : seed);
                } catch (Throwable ignored) {
                }
                PinConfig.MAIN.removeCallbacks(timeout);
                deliverOnce(meta != null ? meta : local, cb, delivered);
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

    // ---------------- 状态机 ----------------

    private static WorkMeta resolveBlocking(WorkMeta seed) {
        // ② 片库详情
        if (seed.pinId != 0) {
            try {
                PinWorkDetail detail = PinApiService.detail(seed.pinId);
                if (detail != null) return fromPinDetail(detail, seed, WorkMeta.ORIGIN_PIN_LIB);
            } catch (PinException ignored) {
            }
        }
        // ③ 片库搜索命中
        String query = !TextUtils.isEmpty(seed.title) ? seed.title : seed.titleOrig;
        PinWork hit = null;
        if (!TextUtils.isEmpty(query)) {
            try {
                PinSearchResult result = PinApiService.search(query, 10, 0);
                hit = pickBest(result, seed);
            } catch (PinException ignored) {
            }
        }
        if (hit != null) {
            try {
                PinWorkDetail detail = PinApiService.detail(hit.id);
                if (detail != null) return fromPinDetail(detail, seed, WorkMeta.ORIGIN_PIN_SEARCH);
            } catch (PinException ignored) {
            }
            return fromPinWork(hit, seed, WorkMeta.ORIGIN_PIN_SEARCH);
        }
        // ④ TMDB 兜底（审查 S5：已知类型只查对应端点；未知类型先 movie 后 tv）
        if (TmdbClient.available()) {
            String q = !TextUtils.isEmpty(seed.titleOrig) ? seed.titleOrig : seed.title;
            boolean knownType = seed.hasWorkType();
            boolean[] tvOrder;
            if (knownType) {
                tvOrder = new boolean[]{!seed.isMovie()};
            } else {
                tvOrder = new boolean[]{false, true};
            }
            for (boolean tv : tvOrder) {
                try {
                    TmdbMeta tmdb;
                    if (seed.tmdbId > 0) {
                        tmdb = TmdbClient.fetchById(seed.tmdbId, tv);
                    } else {
                        tmdb = TmdbClient.searchAndFetch(q, seed.year, tv);
                    }
                    if (tmdb != null) return fromTmdb(tmdb, seed);
                } catch (PinException ignored) {
                } catch (Throwable ignored) {
                }
            }
        }
        // ⑤ 原接口
        WorkMeta local = seed.copy();
        local.origin = WorkMeta.ORIGIN_LOCAL;
        return local;
    }

    /**
     * 片库搜索结果里选出与 seed 同一部片（审查 S4）。
     * <p>硬门槛：归一化片名必须命中（完全相等或互含），标题不匹配的候选<b>直接跳过</b>，
     * 禁止仅凭「年份相同」选中无关条目；无可用片名时返回 null（交给 TMDB 兜底）。
     * 同分时优先「类型一致」再优先「年份差更小」。</p>
     */
    private static PinWork pickBest(PinSearchResult result, WorkMeta seed) {
        if (result == null || result.works == null || result.works.isEmpty()) return null;
        String target = PinText.norm(seed.title);
        if (target.isEmpty()) target = PinText.norm(seed.titleOrig);
        if (target.isEmpty()) return null;
        PinWork best = null;
        int bestScore = Integer.MIN_VALUE;
        int bestYearDiff = Integer.MAX_VALUE;
        boolean bestTypeHit = false;
        for (PinWork w : result.works) {
            if (w == null) continue;
            String n1 = PinText.norm(w.title);
            String n2 = PinText.norm(w.titleOrig);
            boolean exact = target.equals(n1) || (!n2.isEmpty() && target.equals(n2));
            boolean partial = !exact && (
                    (!n1.isEmpty() && (n1.contains(target) || target.contains(n1)))
                            || (!n2.isEmpty() && (n2.contains(target) || target.contains(n2))));
            if (!exact && !partial) continue; // 标题不匹配：不参与候选
            int score = exact ? 6 : 2;
            boolean typeHit = !TextUtils.isEmpty(seed.workType) && seed.workType.equals(w.workType);
            if (typeHit) score += 1;
            int yearDiff = Integer.MAX_VALUE;
            if (seed.year > 0 && w.year > 0) {
                yearDiff = Math.abs(w.year - seed.year);
                if (yearDiff == 0) score += 4;
                else if (yearDiff <= 1) score += 1;
            }
            boolean better;
            if (score > bestScore) {
                better = true;
            } else if (score == bestScore) {
                if (typeHit != bestTypeHit) better = typeHit;
                else better = yearDiff < bestYearDiff;
            } else {
                better = false;
            }
            if (better) {
                bestScore = score;
                bestYearDiff = yearDiff;
                bestTypeHit = typeHit;
                best = w;
            }
        }
        return best;
    }

    private static WorkMeta fromPinDetail(PinWorkDetail d, WorkMeta seed, int origin) {
        WorkMeta m = seed.copy();
        m.origin = origin;
        m.pinId = d.id;
        if (!TextUtils.isEmpty(d.title)) m.title = d.title;
        if (!TextUtils.isEmpty(d.titleOrig)) m.titleOrig = d.titleOrig;
        if (!TextUtils.isEmpty(d.overview)) m.overview = d.overview;
        if (d.year > 0) m.year = d.year;
        if (d.runtime > 0) m.runtime = d.runtime;
        if (d.tmdbId > 0) m.tmdbId = d.tmdbId;
        if (!d.workType.isEmpty()) m.workType = d.workType;
        if (!TextUtils.isEmpty(d.backdrop)) m.backdrop = d.backdrop;
        if (!TextUtils.isEmpty(d.posterHd)) m.posterHd = d.posterHd;
        if (!TextUtils.isEmpty(d.poster)) {
            m.poster = d.poster;
            if (TextUtils.isEmpty(m.posterHd)) m.posterHd = d.poster;
        }
        if (d.score > 0) {
            m.score = d.score;
            m.scoreLabel = d.scoreLabel;
            m.scoreSource = TextUtils.isEmpty(d.scoreSrc) ? d.scoreSource : d.scoreSrc;
        }
        if (d.genres != null && !d.genres.isEmpty()) m.genres = new ArrayList<>(d.genres);
        if (d.directors != null && !d.directors.isEmpty()) m.directors = new ArrayList<>(d.directors);
        if (d.cast != null && !d.cast.isEmpty()) m.cast = new ArrayList<>(d.cast);
        return m;
    }

    private static WorkMeta fromPinWork(PinWork w, WorkMeta seed, int origin) {
        WorkMeta m = seed.copy();
        m.origin = origin;
        m.pinId = w.id;
        if (!TextUtils.isEmpty(w.title)) m.title = w.title;
        if (!TextUtils.isEmpty(w.titleOrig)) m.titleOrig = w.titleOrig;
        if (!TextUtils.isEmpty(w.overview)) m.overview = w.overview;
        if (w.year > 0) m.year = w.year;
        if (w.runtime > 0) m.runtime = w.runtime;
        if (!TextUtils.isEmpty(w.workType)) m.workType = w.workType;
        if (!TextUtils.isEmpty(w.poster)) {
            m.poster = w.poster;
            if (TextUtils.isEmpty(m.posterHd)) m.posterHd = w.poster;
        }
        if (w.score > 0) {
            m.score = w.score;
            m.scoreLabel = w.scoreLabel;
        }
        if (w.genres != null && !w.genres.isEmpty()) m.genres = new ArrayList<>(w.genres);
        return m;
    }

    private static WorkMeta fromTmdb(TmdbMeta t, WorkMeta seed) {
        WorkMeta m = seed.copy();
        m.origin = WorkMeta.ORIGIN_TMDB;
        m.tmdbId = t.tmdbId;
        String title = t.pickTitle(seed.title);
        if (!TextUtils.isEmpty(title)) m.title = title;
        String orig = t.pickOriginalName();
        if (!TextUtils.isEmpty(orig)) m.titleOrig = orig;
        m.overview = t.pickOverview(seed.overview);
        if (!TextUtils.isEmpty(t.posterUrl())) {
            m.poster = t.posterUrl();
            m.posterHd = t.posterUrl();
        }
        if (!TextUtils.isEmpty(t.backdropUrl())) m.backdrop = t.backdropUrl();
        if (t.year > 0) m.year = t.year;
        if (t.runtime > 0) m.runtime = t.runtime;
        if (t.voteAvg > 0) {
            m.score = t.voteAvg;
            m.scoreLabel = "TMDB 评分";
        }
        if (t.genres != null && !t.genres.isEmpty()) m.genres = new ArrayList<>(t.genres);
        if (t.directors != null && !t.directors.isEmpty()) m.directors = new ArrayList<>(t.directors);
        if (t.cast != null && !t.cast.isEmpty()) m.cast = new ArrayList<>(t.cast);
        if (TextUtils.isEmpty(m.workType)) {
            m.workType = t.isMovie() ? PinConfig.CH_MOVIE : PinConfig.CH_SERIES;
        }
        return m;
    }
}
