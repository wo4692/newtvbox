package com.github.tvbox.osc.pin.content;

import com.github.tvbox.osc.pin.model.PinWork;

import java.io.Serializable;

/**
 * 首页 / 热播 / 榜单统一展示体。
 *
 * <p>任何页面均只认本模型：{@link #tmdbCard} 与 {@link #externalCard} 二选一，
 * 外源卡绝不构造 {@code WorkMeta}、绝不写 {@code WD_PIN_ID}/{@code WD_TMDB_ID}。</p>
 */
public final class ChartCard implements Serializable {

    public ChartItemKind kind = ChartItemKind.EXTERNAL_CARD;
    public String displayTitle = "";
    /** 仅当 title_orig != title 时非空，用于副标题展示。 */
    public String displaySubtitle = "";
    public String displayPoster = "";
    public String displayScore = "";
    public int displayYear;
    public String scoreSource = "";
    public String searchTitle = "";
    public int rank;
    public PinWork tmdbCard;
    public ExternalChartCard externalCard;

    public boolean isTmdb() {
        return kind == ChartItemKind.TMDB_CARD && tmdbCard != null;
    }

    public static ChartCard fromPinWork(PinWork w, int rank) {
        if (w == null) return null;
        ChartCard c = new ChartCard();
        c.kind = ChartItemKind.TMDB_CARD;
        c.tmdbCard = w;
        c.rank = rank;
        c.displayTitle = safe(w.title);
        c.displaySubtitle = !safe(w.titleOrig).isEmpty() && !safe(w.titleOrig).equals(c.displayTitle)
                ? safe(w.titleOrig) : "";
        c.displayPoster = com.github.tvbox.osc.pin.image.PosterResolver.normalizePath(w.poster);
        c.displayScore = w.scoreText();
        c.displayYear = w.displayYear();
        c.scoreSource = w.scoreLabel;
        c.searchTitle = c.displayTitle;
        return c;
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
