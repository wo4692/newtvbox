package com.github.tvbox.osc.pin.entry;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cache.VodCollect;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.local.LocalLibrary;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.pin.local.LocalWork;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.pin.model.PinWork;
import com.github.tvbox.osc.pin.person.TmdbCredit;
import com.github.tvbox.osc.pin.search.TmdbVideoItem;
import com.github.tvbox.osc.pin.similar.SimilarCard;
import com.github.tvbox.osc.pin.ui.WorkDetailActivity;
import com.github.tvbox.osc.util.SeasonTitle;

/**
 * 进入 {@link WorkDetailActivity} 的唯一跳转出口（禁止各页面自行拼 extra）。
 *
 * <p>统一 extras：
 * {@code wd_pin_id(long) wd_tmdb_id(long) wd_media_type wd_title wd_year(int) wd_poster wd_work_type wd_from}
 * {@code wd_seed_source_key wd_seed_vod_id wd_seed_pic wd_seed_note wd_seed_type wd_seed_area
 * wd_seed_lang wd_seed_actor wd_seed_director wd_seed_des wd_seed_year(int)}</p>
 *
 * <p>约束：{@code wd_seed_source_key + wd_seed_vod_id} 非空 → 右栏无条件置顶该「带入片源」条目
 * （片库/TMDB 都未命中也能播）；seed 缺源（源被删）→ 只带 wd_title，右栏按标题匹配可见源；
 * 两者皆无 → 右栏空态。</p>
 */
public final class WorkEntry {

    public static final String WD_PIN_ID = "wd_pin_id";
    public static final String WD_TMDB_ID = "wd_tmdb_id";
    public static final String WD_TITLE = "wd_title";
    public static final String WD_TITLE_ORIG = "wd_title_orig";
    public static final String WD_YEAR = "wd_year";
    public static final String WD_POSTER = "wd_poster";
    /** v3.1.30：TMDB 横图 backdrop（仅无竖版海报时作详情大图兜底，CENTER_CROP）。 */
    public static final String WD_BACKDROP = "wd_backdrop";
    public static final String WD_WORK_TYPE = "wd_work_type";
    /** v3.1.25：TMDB 媒体类型（"movie"/"tv"），与 {@link #WD_TMDB_ID} 共同锁定身份命名空间。 */
    public static final String WD_MEDIA_TYPE = "wd_media_type";
    public static final String WD_FROM = "wd_from";
    /** v3.1.19：带季片名搜索命中 TMDB 季详情时带入的季号（0 = 无季）。 */
    public static final String WD_SEASON = "wd_season";
    /** v3.1.19：带季标题（如「现在就出发 第4季」），右栏片源匹配与左栏标题都用它。 */
    public static final String WD_SEASON_TITLE = "wd_season_title";
    /** v3.1.19：TMDB 季简介（带季查询时角色同 WD_TITLE，MetaResolver 不再覆盖）。 */
    public static final String WD_OVERVIEW = "wd_overview";

    public static final String WD_SEED_SOURCE_KEY = "wd_seed_source_key";
    public static final String WD_SEED_VOD_ID = "wd_seed_vod_id";
    public static final String WD_SEED_PIC = "wd_seed_pic";
    public static final String WD_SEED_NOTE = "wd_seed_note";
    public static final String WD_SEED_TYPE = "wd_seed_type";
    public static final String WD_SEED_AREA = "wd_seed_area";
    public static final String WD_SEED_LANG = "wd_seed_lang";
    public static final String WD_SEED_ACTOR = "wd_seed_actor";
    public static final String WD_SEED_DIRECTOR = "wd_seed_director";
    public static final String WD_SEED_DES = "wd_seed_des";
    public static final String WD_SEED_YEAR = "wd_seed_year";

    public static final String FROM_HOME_LIST = "home_list";
    public static final String FROM_HOME_REC = "home_rec";
    public static final String FROM_SEARCH = "search";
    public static final String FROM_FAST_SEARCH = "fast_search";
    public static final String FROM_FILTER = "pin_filter";
    public static final String FROM_COLLECT = "collect";
    public static final String FROM_HISTORY = "history";
    public static final String FROM_PIN = "pin";
    public static final String FROM_PERSON = "person";
    /** v3.1.36：简介页「相似影片」卡片跳转来源。 */
    public static final String FROM_SIMILAR = "similar";

    private WorkEntry() {
    }

    /** 首页片单卡片：Video 字段最全（year/type/des/actor/director/note）；标题按 TMDB 检索口径清洗。 */
    public static void openFromVideo(Context c, Movie.Video v, String from) {
        if (c == null || v == null) return;
        String raw = safe(v.name);
        String title = cleanedTitleForEntry(raw);
        int year = entryYear(raw, v.year);
        String workType = entryWorkType(raw, v.type);
        Bundle b = new Bundle();
        b.putLong(WD_PIN_ID, 0L);
        b.putString(WD_TITLE, title);
        b.putInt(WD_YEAR, year);
        b.putString(WD_POSTER, safe(v.pic));
        b.putString(WD_WORK_TYPE, workType);
        b.putString(WD_MEDIA_TYPE, mediaTypeOfWorkType(workType));
        b.putString(WD_FROM, from == null ? "" : from);
        putSeasonFromTitle(b, raw, title);
        putSeed(b, v);
        startWithLocalIdentity(c, b, title, year, mediaTypeOfWorkType(workType));
    }

    /**
     * 收藏：{@code VodCollect} 只有 name/pic/sourceKey/vodId 四个业务字段，
     * 因此 seed 元数据（title/pic）无论源是否存活都要带；seed 源只在存活时带。
     * 审查 G3：标题清洗 / 年份提取 / 类型推断与首页/搜索入口统一（共用 helper）。
     */
    public static void openFromCollect(Context c, VodCollect v, boolean sourceAlive) {
        if (c == null || v == null) return;
        String raw = safe(v.name);
        String title = cleanedTitleForEntry(raw);
        Bundle b = new Bundle();
        b.putLong(WD_PIN_ID, 0L);
        b.putString(WD_TITLE, title);
        b.putInt(WD_YEAR, entryYear(raw, 0));
        b.putString(WD_POSTER, safe(v.pic));
        String workType = entryWorkType(raw, "");
        b.putString(WD_WORK_TYPE, workType);
        b.putString(WD_MEDIA_TYPE, mediaTypeOfWorkType(workType));
        b.putString(WD_FROM, FROM_COLLECT);
        putSeasonFromTitle(b, raw, title);
        b.putString(WD_SEED_PIC, safe(v.pic));
        if (sourceAlive && !TextUtils.isEmpty(v.sourceKey) && !TextUtils.isEmpty(v.vodId)) {
            b.putString(WD_SEED_SOURCE_KEY, v.sourceKey);
            b.putString(WD_SEED_VOD_ID, v.vodId);
        }
        startWithLocalIdentity(c, b, title, b.getInt(WD_YEAR, 0), mediaTypeOfWorkType(workType));
    }

    /**
     * 历史：VodInfo 字段最全；审查 G3：标题/年份/类型同样走统一 helper。
     *
     * @deprecated v3.1.35 起历史入口已统一改走 {@code HistoryDirectPlay.resumeFromVod}
     * （{@code HistoryActivity} 与「首页推荐=历史」卡片直达原片源全屏续播），
     * 本方法仅作遗留兼容保留，禁止再接入历史点击路径。
     */
    @Deprecated
    public static void openFromHistory(Context c, VodInfo v, boolean sourceAlive) {
        if (c == null || v == null) return;
        String raw = safe(v.name);
        String title = cleanedTitleForEntry(raw);
        Bundle b = new Bundle();
        b.putLong(WD_PIN_ID, 0L);
        b.putString(WD_TITLE, title);
        b.putInt(WD_YEAR, entryYear(raw, v.year));
        b.putString(WD_POSTER, safe(v.pic));
        String workType = entryWorkType(raw, v.type);
        b.putString(WD_WORK_TYPE, workType);
        b.putString(WD_MEDIA_TYPE, mediaTypeOfWorkType(workType));
        b.putString(WD_FROM, FROM_HISTORY);
        putSeasonFromTitle(b, raw, title);
        b.putString(WD_SEED_PIC, safe(v.pic));
        b.putString(WD_SEED_NOTE, safe(v.note));
        b.putString(WD_SEED_TYPE, safe(v.type));
        b.putString(WD_SEED_AREA, safe(v.area));
        b.putString(WD_SEED_LANG, safe(v.lang));
        b.putString(WD_SEED_ACTOR, safe(v.actor));
        b.putString(WD_SEED_DIRECTOR, safe(v.director));
        b.putString(WD_SEED_DES, safe(v.des));
        b.putInt(WD_SEED_YEAR, v.year);
        if (sourceAlive && !TextUtils.isEmpty(v.sourceKey) && !TextUtils.isEmpty(v.id)) {
            b.putString(WD_SEED_SOURCE_KEY, v.sourceKey);
            b.putString(WD_SEED_VOD_ID, v.id);
        }
        startWithLocalIdentity(c, b, title, b.getInt(WD_YEAR, 0), mediaTypeOfWorkType(workType));
    }

    /** 片库（本地库）结果跳转：带 pinId/tmdbId/title/titleOrig/year/poster/workType。 */
    public static void openFromPin(Context c, PinWork w, String from) {
        if (c == null || w == null) return;
        Bundle b = new Bundle();
        b.putLong(WD_PIN_ID, w.id);
        b.putLong(WD_TMDB_ID, w.tmdbId);
        b.putString(WD_TITLE, safe(w.title));
        b.putString(WD_TITLE_ORIG, safe(w.titleOrig));
        b.putInt(WD_YEAR, w.year);
        b.putString(WD_POSTER, safe(w.poster));
        b.putString(WD_WORK_TYPE, safe(w.workType));
        b.putString(WD_MEDIA_TYPE, mediaTypeOfWorkType(safe(w.workType)));
        b.putString(WD_FROM, from == null ? FROM_PIN : from);
        start(c, b);
    }

    /**
     * v3.1.2 人物页作品跳转：优先按 tmdbId 命中本地库，未命中则仅带 TMDB 元数据进
     * {@link WorkDetailActivity}（不写 seed extras，右栏照常全量匹配片源）。
     */
    public static void openFromTmdbCredit(final Context c, final TmdbCredit credit, final String from) {
        if (c == null || credit == null || credit.tmdbId <= 0) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                final LocalWork local = LocalLibrary.findByTmdbId(credit.tmdbId, credit.mediaType);
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!activityAlive(c)) return;
                        if (local != null) {
                            openFromPin(c, local.toPinWork(), from == null ? FROM_PERSON : from);
                            return;
                        }
                        Bundle b = new Bundle();
                        b.putLong(WD_PIN_ID, 0L);
                        b.putLong(WD_TMDB_ID, credit.tmdbId);
                        b.putString(WD_MEDIA_TYPE, mediaTypeOfTmdb(credit.mediaType));
                        String title = TextUtils.isEmpty(credit.title) ? credit.titleOrig : credit.title;
                        b.putString(WD_TITLE, safe(title));
                        b.putString(WD_TITLE_ORIG, safe(credit.titleOrig));
                        b.putInt(WD_YEAR, credit.year);
                        // v3.1.30：海报 / backdrop 分别归一 w500；详情大图由 PosterResolver 决定竖版优先
                        b.putString(WD_POSTER, PosterResolver.normalizePath(credit.posterPath));
                        b.putString(WD_BACKDROP, PosterResolver.normalizePath(credit.backdropPath));
                        b.putString(WD_WORK_TYPE, "tv".equals(credit.mediaType)
                                ? PinConfig.CH_SERIES : PinConfig.CH_MOVIE);
                        b.putString(WD_FROM, from == null ? FROM_PERSON : from);
                        start(c, b);
                    }
                });
            }
        });
    }

    /**
     * v3.1.4 TMDB 直搜影视卡片跳转：始终以搜索卡 {@code v} 的 tmdbId/mediaType/year/title/poster
     * 作为身份进入 {@link WorkDetailActivity}；本地库仅按 {@code (tmdbId, mediaType)} 精确命中且
     * 年份一致（±1）时补 {@link #WD_PIN_ID}（保住收藏/进度/绑定），绝不替换身份（v3.1.28 身份防御加固）。
     */
    public static void openFromTmdbResult(final Context c, final TmdbVideoItem v, final String from) {
        openFromTmdbResult(c, v, from, null);
    }

    /**
     * v3.1.8 带启动回调重载：{@code onOpened} 在 WorkDetailActivity 已真正 startActivity 后于主线程调用
     * （搜索页唯一结果直达简介时用于随后关闭搜索页，避免先 finish 导致 activityAlive 检查失败）。
     */
    public static void openFromTmdbResult(final Context c, final TmdbVideoItem v, final String from,
                                          final Runnable onOpened) {
        if (c == null || v == null || v.tmdbId <= 0) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                final LocalWork local = LocalLibrary.findByTmdbId(v.tmdbId, v.mediaType);
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!activityAlive(c)) return;
                        // v3.1.28：统一走 Bundle 分支，绝不按本地库行身份替换搜索卡身份。
                        // 本地库 tmdb_id 脏映射或元数据过期时，openFromPin 会把 1999 卡串到 2007 页；
                        // 仅在本地库条目年份与搜索卡一致（±1）时才带 local.id 保住收藏/进度/绑定，
                        // 否则写 0L，避免脏映射把绑定串到另一部作品；其余身份字段一律以搜索卡 v 为准。
                        Bundle b = new Bundle();
                        boolean pinYearOk = local != null && local.year > 0
                                && Math.abs(local.year - v.year) <= 1;
                        b.putLong(WD_PIN_ID, pinYearOk ? local.id : 0L);
                        b.putLong(WD_TMDB_ID, v.tmdbId);
                        b.putString(WD_MEDIA_TYPE, mediaTypeOfTmdb(v.mediaType));
                        // v3.1.19：带季富化后 v.title 已是带季标题，且 year/poster/overview 均为季级数据
                        String title = TextUtils.isEmpty(v.title) ? v.originalTitle : v.title;
                        b.putString(WD_TITLE, safe(title));
                        b.putString(WD_TITLE_ORIG, safe(v.originalTitle));
                        b.putInt(WD_YEAR, v.year);
                        // v3.1.30：海报 / backdrop 分别归一 w500；详情大图由 PosterResolver 决定竖版优先
                        b.putString(WD_POSTER, PosterResolver.normalizePath(v.posterPath));
                        b.putString(WD_BACKDROP, PosterResolver.normalizePath(v.backdropPath));
                        b.putString(WD_WORK_TYPE, v.isTv()
                                ? PinConfig.CH_SERIES : PinConfig.CH_MOVIE);
                        b.putString(WD_FROM, from == null ? FROM_SEARCH : from);
                        // v3.1.29 A1/L1：搜索卡已解析的简介（带季时即季简介）统一在此无条件写入，
                        // 带季分支不再重复赋值，也绝不写入任何身份字段。
                        b.putString(WD_OVERVIEW, safe(v.overview));
                        if (v.seasonNumber > 0 && v.seasonEnriched) {
                            String seasonTitle = TextUtils.isEmpty(v.seasonTitle) ? title : v.seasonTitle;
                            b.putInt(WD_SEASON, v.seasonNumber);
                            b.putString(WD_SEASON_TITLE, safe(seasonTitle));
                            b.putString(WD_TITLE, safe(seasonTitle));
                        }
                        start(c, b);
                        if (onOpened != null) onOpened.run();
                    }
                });
            }
        });
    }

    /**
     * v3.1.36 相似影片卡片跳转：仅按 {@code abs(id) + work_type} 直达对应简介页。
     *
     * <p>身份一律以卡片为准（{@link #WD_TMDB_ID} / {@link #WD_MEDIA_TYPE} / {@link #WD_WORK_TYPE}），
     * 绝不写任何 seed extras，绝不按名称猜身份；沿用 {@link #openFromTmdbResult} 的
     * {@link LocalLibrary#findByTmdbId(long, String)} + 年份 ±1 才补 {@link #WD_PIN_ID}
     * （{@link PinConfig#LIB_IO} + {@code activityAlive}），保住收藏/进度/绑定而不替换身份。</p>
     */
    public static void openFromSimilar(final Context c, final SimilarCard card, final String from) {
        if (c == null || card == null || card.tmdbId <= 0) return;
        final String mediaType = card.mediaType();
        if (TextUtils.isEmpty(mediaType)) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                final LocalWork local = LocalLibrary.findByTmdbId(card.tmdbId, mediaType);
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!activityAlive(c)) return;
                        Bundle b = new Bundle();
                        boolean pinYearOk = local != null && local.year > 0 && card.year > 0
                                && Math.abs((long) local.year - (long) card.year) <= 1;
                        b.putLong(WD_PIN_ID, pinYearOk ? local.id : 0L);
                        b.putLong(WD_TMDB_ID, card.tmdbId);
                        b.putString(WD_MEDIA_TYPE, mediaType);
                        b.putString(WD_TITLE, safe(card.displayTitle()));
                        b.putString(WD_TITLE_ORIG, safe(card.titleOrig));
                        b.putInt(WD_YEAR, card.year);
                        b.putString(WD_POSTER, PosterResolver.normalizePath(card.poster));
                        b.putString(WD_WORK_TYPE, safe(card.workType));
                        b.putString(WD_FROM, from == null ? FROM_SIMILAR : from);
                        start(c, b);
                    }
                });
            }
        });
    }

    // ---------------- v3.1.3 审查 G3：简介页入口统一的标题清洗 / 年份提取 / 类型推断 ----------------

    /** 片名按 TMDB 检索口径清洗；清洗为空时回退原文（去首尾空白）。 */
    private static String cleanedTitleForEntry(String raw) {
        String clean = PinText.cleanTitleForTmdb(raw);
        return clean.isEmpty() ? safe(raw) : clean;
    }

    /**
     * v3.1.22：收藏 / 历史 / 首页片单入口与带季搜索保持一致 —— 标题带季号时写入
     * {@link #WD_SEASON} / {@link #WD_SEASON_TITLE}，右栏只显示该季片源。
     *
     * <p>v3.1.22-FIX：清洗前先对 {@code raw} 调 {@link SeasonTitle#parseQuery}，避免
     * {@code 现在就出发 S04 / Season 4} 被 {@code PinText.cleanTitleForTmdb} 剥离季标后漏识别；
     * 若清洗后标题已无显式季标，则用「清洗基名 + 第N季」还原中文季标。尾随数字（庆余年2）
     * 与无基名季标（S02）由 {@link SeasonTitle#parseQuery} 口径天然排除。</p>
     */
    private static void putSeasonFromTitle(Bundle b, String raw, String title) {
        if (b == null) return;
        SeasonTitle.Parsed rp = SeasonTitle.parseQuery(raw);
        SeasonTitle.Parsed tp = SeasonTitle.parseQuery(title);
        if (rp.hasSeason && rp.season > 0) {
            b.putInt(WD_SEASON, rp.season);
            if (tp.hasSeason && tp.season > 0) {
                b.putString(WD_SEASON_TITLE, title);
            } else {
                String base = TextUtils.isEmpty(title) ? rp.baseRaw : title;
                if (!TextUtils.isEmpty(base)) {
                    b.putString(WD_SEASON_TITLE, base + " 第" + rp.season + "季");
                }
            }
            return;
        }
        if (tp.hasSeason && tp.season > 0) {
            b.putInt(WD_SEASON, tp.season);
            b.putString(WD_SEASON_TITLE, title);
        }
    }

    /** 已有年份优先，否则从片名提取。 */
    private static int entryYear(String raw, int providedYear) {
        return providedYear > 0 ? providedYear : PinText.extractYear(raw);
    }

    /** v3.1.25：由片库频道推导 TMDB 媒体类型；未知返回空串。 */
    private static String mediaTypeOfWorkType(String workType) {
        return WorkMeta.mediaTypeOfWorkType(workType);
    }

    /** v3.1.25：归一化 TMDB 直搜 / 人物作品页的 mediaType（仅认 movie/tv）。 */
    private static String mediaTypeOfTmdb(String raw) {
        if ("tv".equals(raw)) return "tv";
        if ("movie".equals(raw)) return "movie";
        return "";
    }

    /** 类型提示优先（{@code channelFromType}），为空时按片名关键词推测。 */
    private static String entryWorkType(String raw, String typeHint) {
        String workType = PinText.channelFromType(typeHint);
        if (!TextUtils.isEmpty(workType)) return workType;
        String lower = safe(raw).toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("电视剧") || lower.contains("连续剧") || lower.contains("剧集")
                || lower.contains("全集") || lower.matches(".*第\\s*\\d+\\s*集.*")) {
            return PinConfig.CH_SERIES;
        }
        if (lower.contains("电影")) return PinConfig.CH_MOVIE;
        return "";
    }

    private static boolean activityAlive(Context c) {
        if (!(c instanceof Activity)) return c != null;
        Activity a = (Activity) c;
        return !a.isFinishing() && !a.isDestroyed();
    }

    private static void putSeed(Bundle b, Movie.Video v) {
        if (b == null || v == null) return;
        b.putString(WD_SEED_PIC, safe(v.pic));
        b.putString(WD_SEED_NOTE, safe(v.note));
        b.putString(WD_SEED_TYPE, safe(v.type));
        b.putString(WD_SEED_AREA, safe(v.area));
        b.putString(WD_SEED_LANG, safe(v.lang));
        b.putString(WD_SEED_ACTOR, safe(v.actor));
        b.putString(WD_SEED_DIRECTOR, safe(v.director));
        b.putString(WD_SEED_DES, safe(v.des));
        b.putInt(WD_SEED_YEAR, v.year);
        if (!TextUtils.isEmpty(v.sourceKey) && !TextUtils.isEmpty(v.id)) {
            b.putString(WD_SEED_SOURCE_KEY, v.sourceKey);
            b.putString(WD_SEED_VOD_ID, v.id);
        }
    }

    /**
     * v3.1.26：首页 / 收藏 / 历史入口在 LIB_IO 上做一次「本地库严格精确命中 + 年份一致」查询，
     * 命中时补写 {@link #WD_TMDB_ID} / {@link #WD_MEDIA_TYPE} / {@link #WD_PIN_ID}；
     * 严格不按名称猜 id（LocalLibrary.findByTitle 已是唯一严格命中），查库失败则仅用 seed 字段进入。
     */
    private static void startWithLocalIdentity(final Context c, final Bundle b,
                                               final String title, final int year,
                                               final String mediaType) {
        if (!(c instanceof Activity) || TextUtils.isEmpty(title) || year <= 0) {
            start(c, b);
            return;
        }
        try {
            PinConfig.LIB_IO.execute(new Runnable() {
                @Override
                public void run() {
                    LocalWork lw = null;
                    try {
                        lw = LocalLibrary.findByTitle(title, "", year, mediaType);
                    } catch (Throwable ignored) {
                    }
                    if (lw != null && lw.tmdbId > 0 && lw.year > 0 && Math.abs(lw.year - year) <= 1) {
                        b.putLong(WD_PIN_ID, lw.id);
                        b.putLong(WD_TMDB_ID, lw.tmdbId);
                        b.putString(WD_MEDIA_TYPE, lw.isMovie() ? "movie" : "tv");
                    }
                    PinConfig.MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!activityAlive(c)) return;
                            start(c, b);
                        }
                    });
                }
            });
        } catch (Throwable th) {
            start(c, b);
        }
    }

    private static void start(Context c, Bundle b) {
        Intent intent = new Intent(c, WorkDetailActivity.class);
        intent.putExtras(b);
        if (!(c instanceof android.app.Activity)) {
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        c.startActivity(intent);
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
