package com.github.tvbox.osc.pin.similar;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinApiService;
import com.github.tvbox.osc.pin.meta.WorkMeta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 相似影片卡片模型（v3.1.36）。
 *
 * <p>端上零计算、零筛选：权重、12 维标签、语种/四频道硬约束、排除续集、CN 合规名单
 * 全在后端 {@code sim_{work_type}_{lang}} 预计算表完成；端上只认后端 Top10 顺序。</p>
 *
 * <p>身份约定（与内容库 ID 一致）：{@code id > 0} → 电影、{@code tmdbId = id}；
 * {@code id < 0}（排除 {@link Long#MIN_VALUE}）→ {@code tmdbId = -id}，
 * 频道由 {@code work_type} 决定。外源 {@code db.../tt...} 一律丢弃，绝不伪造身份。</p>
 */
public final class SimilarCard {

    public final long id;
    public final long tmdbId;
    public final String workType;
    public final String title;
    public final String titleOrig;
    public final String poster;
    public final double voteAvg;
    public final int year;
    public final List<String> genres;
    /** 后端原始相似度，仅作排序依据，绝不展示百分比。 */
    public final double rawSim;
    /** 后端综合分，仅作排序依据，绝不展示百分比。 */
    public final double score;
    /** 条目就绪标记，false 的条目一律丢弃。 */
    public final boolean ready;

    public SimilarCard(long id, long tmdbId, String workType, String title, String titleOrig,
                       String poster, double voteAvg, int year, List<String> genres,
                       double rawSim, double score, boolean ready) {
        this.id = id;
        this.tmdbId = tmdbId;
        this.workType = workType == null ? "" : workType;
        this.title = title == null ? "" : title;
        this.titleOrig = titleOrig == null ? "" : titleOrig;
        this.poster = poster == null ? "" : poster;
        this.voteAvg = voteAvg;
        this.year = year;
        this.genres = genres == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(genres));
        this.rawSim = rawSim;
        this.score = score;
        this.ready = ready;
    }

    /**
     * work_type → TMDB mediaType：严格沿用既有 {@link WorkMeta#mediaTypeOfWorkType(String)}，
     * 经 {@link PinApiService#normalizeWorkType(String)} 归一后再映射，不另起映射。
     */
    public String mediaType() {
        return WorkMeta.mediaTypeOfWorkType(PinApiService.normalizeWorkType(workType));
    }

    /** 展示片名：title → title_orig → 「未命名」。 */
    public String displayTitle() {
        if (!TextUtils.isEmpty(title)) return title;
        if (!TextUtils.isEmpty(titleOrig)) return titleOrig;
        return "未命名";
    }

    /** 评分角标：仅 voteAvg ∈ (0, 10] 显示 1 位小数（Locale.ROOT），否则返回空串。 */
    public String displayScore() {
        if (voteAvg <= 0d || voteAvg > 10d || Double.isNaN(voteAvg) || Double.isInfinite(voteAvg)) {
            return "";
        }
        return String.format(Locale.ROOT, "%.1f", voteAvg);
    }

    /** 焦点锚点 / 回焦稳定 key：{@code sim|abs(id)|workType}。 */
    public String anchorKey() {
        long absId = id == Long.MIN_VALUE ? tmdbId : Math.abs(id);
        return "sim|" + absId + "|" + PinApiService.normalizeWorkType(workType);
    }

    /** 合法的受支持频道（movie/series/variety/anime，含 tv → series 归一）。 */
    public boolean hasKnownChannel() {
        return PinConfig.isKnownChannel(PinApiService.normalizeWorkType(workType));
    }
}
