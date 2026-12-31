package com.github.tvbox.osc.pin.local;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.TextUtils;
import android.util.Log;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.model.PinSearchResult;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.SeasonTitle;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * 内置本地片库（v3.1.1）：{@code assets/pinlib.db.gz} → 首次解压到 {@code files/pinlib/pinlib.db}
 * → 单一常驻 {@link SQLiteDatabase} 连接查询（优先读写以支持海报空列写回，失败回落只读）。
 *
 * <p>线程约定：所有 IO（解压/打开/查询）只在 {@link PinConfig#LIB_IO} 上串行执行；
 * 对外回调统一切回主线程；UI 线程零 IO。</p>
 *
 * <p>数据契约（与 {@code gen_pinlib.py} 一致，schema_version=1 / mapping_version=1）：
 * 表 {@code works}(id, tmdb_id, channel[0电影1剧集2综艺3动画], title, title_orig, title_norm, orig_norm,
 * year, genres_mask, country_mask, score, vote_avg, douban, poster, hot_rank) 与 {@code meta(k,v)}。</p>
 */
public final class LocalLibrary {

    private static final String TAG = "LocalLibrary";

    /** 列表/卡片使用的 sourceKey 标记（{@code Movie.Video.sourceKey}）。 */
    public static final String SOURCE_KEY = "pinlib";

    /**
     * 仓库内资产文件名（gzip）。注意：AGP 打包时会把 assets 下的 .gz 自动解压，
     * 最终 APK 内条目可能变成 {@code assets/pinlib.db}，因此安装时两种名字都要兼容。
     */
    private static final String ASSET_NAME = "pinlib.db.gz";
    /** 兼容 AGP 已自动解压的打包结果（明文 SQLite）。 */
    private static final String ASSET_NAME_PLAIN = "pinlib.db";
    private static final String DIR_NAME = "pinlib";
    private static final String DB_NAME = "pinlib.db";
    private static final String VERSION_FILE = "version";
    private static final int SCHEMA_VERSION = 1;
    private static final int SEARCH_CANDIDATE_LIMIT = 1000;
    /**
     * v3.1.1 审查 I4：1~2 个字符的查询（如「的」「2」）命中面很大，按评分截断 1000 条会丢长尾，
     * 放宽到 5000；SQL 侧同时改为「短标题优先」（length(title_norm) ASC），优先保住完全相等/前缀命中。
     */
    private static final int SEARCH_CANDIDATE_LIMIT_SHORT = 5000;

    private static final String COLUMNS =
            "id,tmdb_id,channel,title,title_orig,year,genres_mask,country_mask,score,vote_avg,douban,poster,hot_rank";

    private static final Object LOCK = new Object();
    private static volatile Context APP;
    private static volatile boolean INIT_CALLED;
    private static volatile boolean FAILED;
    private static volatile SQLiteDatabase DB;
    /** 单一连接是否具备写权限（优先 OPEN_READWRITE，失败回落只读）。 */
    private static volatile boolean DB_WRITABLE;
    private static volatile String INFO = "";

    private LocalLibrary() {
    }

    // ---------------- 对外 API ----------------

    /** 幂等初始化：异步在 LIB_IO 上解压/打开，UI 线程零 IO。 */
    public static void init(Context ctx) {
        if (ctx == null) return;
        if (INIT_CALLED) return;
        APP = ctx.getApplicationContext();
        INIT_CALLED = true;
        if (!PinConfig.localLibraryEnabled()) {
            INFO = "内置库已禁用";
            return;
        }
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    getDb();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static boolean isReady() {
        SQLiteDatabase d = DB;
        return d != null && d.isOpen();
    }

    /**
     * v3.1.1 审查 M3：给失败态一个恢复入口。一次偶发失败（首次解压/升级瞬间 IO 异常）后不再
     * 「进程内永久空列表」——下次查询、重进分类或下拉刷新时调用本方法清掉 FAILED 并异步重试一次。
     * 幂等：非 FAILED 时只是一次 boolean 判断（可在主线程调用，不做 IO）。
     */
    public static void retryIfFailed() {
        if (!FAILED) return;
        synchronized (LOCK) {
            if (!FAILED) return;
            FAILED = false;
            INFO = "";
        }
        if (!PinConfig.localLibraryEnabled()) return;
        if (APP == null) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    getDb();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 版本/条数/生成时间（纯内存读取，不做 IO，可在主线程调用）。 */
    public static String libInfo() {
        if (!PinConfig.localLibraryEnabled()) return "内置库已禁用";
        if (FAILED) return "内置库不可用";
        String s = INFO;
        if (!TextUtils.isEmpty(s)) return s;
        if (!INIT_CALLED) return "内置库未初始化";
        return "内置库加载中…";
    }

    public interface Callback {
        void onPage(LocalPage page, Throwable err);
    }

    public interface SearchCallback {
        void onResult(PinSearchResult result, Throwable err);
    }

    /** 一页筛选结果。 */
    public static final class LocalPage {
        public List<LocalWork> items = new ArrayList<>();
        public int total;
        public int offset;
        public boolean hasMore;
    }

    /** 分页筛选查询（回调在主线程）。 */
    public static void queryAsync(final LocalFilterQuery q, final Callback cb) {
        if (q == null) {
            postPage(cb, new LocalPage(), null);
            return;
        }
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                LocalPage page = null;
                Throwable err = null;
                try {
                    if (q.impossible) {
                        page = new LocalPage();
                    } else {
                        SQLiteDatabase d = getDb();
                        if (d == null) {
                            err = new IllegalStateException("本地片库未就绪");
                        } else {
                            page = querySync(d, q);
                        }
                    }
                } catch (Throwable th) {
                    err = th;
                }
                postPage(cb, page, err);
            }
        });
    }

    /** 本地搜索（片名归一后 LIKE 粗筛 + FilterEngine 严格匹配过滤 + 完全相等>前缀>包含 排序）。 */
    public static void searchAsync(final String query, final int limit, final int offset, final SearchCallback cb) {
        final String q = query == null ? "" : query;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                PinSearchResult result = null;
                Throwable err = null;
                try {
                    SQLiteDatabase d = getDb();
                    if (d == null) {
                        err = new IllegalStateException("本地片库未就绪");
                    } else {
                        result = searchSync(d, q, limit, offset);
                    }
                } catch (Throwable th) {
                    err = th;
                }
                final PinSearchResult rr = result;
                final Throwable re = err;
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) cb.onResult(rr, re);
                    }
                });
            }
        });
    }

    /** 按片库 id 取一行（IO 线程同步调用，详情页用）。 */
    public static LocalWork byId(long id) {
        if (id == 0) return null;
        try {
            SQLiteDatabase d = getDb();
            if (d == null) return null;
            Cursor c = null;
            try {
                c = d.rawQuery("SELECT " + COLUMNS + " FROM works WHERE id = ? LIMIT 1",
                        new String[]{String.valueOf(id)});
                if (c.moveToFirst()) return readRow(c);
            } finally {
                closeQuietly(c);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * v3.1.25：无 id 入口的严格片名命中（A1 防护，IO 线程同步调用）。
     * <p>移除旧版按 score/hot_rank 猜最优与跨标题互含兜底；硬门槛：
     * <ol>
     *   <li>仅接受归一后完全相等（title_norm 或 orig_norm）；</li>
     *   <li>年份已知（year&gt;0）：库行年份必须已知且年份差 ≤1；
     *       年份未知（year&lt;=0）：仅接受库行 year&lt;=0 且双方译名与原名均归一非空且相等；</li>
     *   <li>双方原名均已知时必须归一相等；双方译名均已知时必须归一相等；</li>
     *   <li>{@code mediaType} 已知时须与本地频道一致（movie ↔ 0；tv ↔ 1/2/3）；</li>
     *   <li>过滤后候选必须唯一，否则返回 null（宁可只按 seed 自身字段渲染）。</li>
     * </ol>
     */
    public static LocalWork findByTitle(String title, String titleOrig, int year) {
        return findByTitle(title, titleOrig, year, "");
    }

    public static LocalWork findByTitle(String title, String titleOrig, int year, String mediaType) {
        try {
            SQLiteDatabase d = getDb();
            if (d == null) return null;
            String n1 = PinText.norm(title);
            String n2 = PinText.norm(titleOrig);
            if (n1.isEmpty() && n2.isEmpty()) return null;
            String wantType = "tv".equals(mediaType) ? "tv" : ("movie".equals(mediaType) ? "movie" : "");

            ArrayList<LocalWork> exact = new ArrayList<>();
            Cursor c = null;
            try {
                c = d.rawQuery("SELECT " + COLUMNS + " FROM works WHERE title_norm = ? OR orig_norm = ? "
                        + "LIMIT 20", new String[]{n1, n2});
                while (c.moveToNext()) exact.add(readRow(c));
            } finally {
                closeQuietly(c);
            }
            // 触达上限说明同名词条可能更多，不认为唯一
            if (exact.isEmpty() || exact.size() >= 20) return null;

            LocalWork only = null;
            for (LocalWork w : exact) {
                if (w == null) continue;
                if (year > 0) {
                    if (w.year <= 0 || Math.abs(w.year - year) > 1) continue;
                } else if (w.year > 0) {
                    continue; // 无年份入口不猜有年份的库行
                }
                if (!wantType.isEmpty() && !wantType.equals(w.isMovie() ? "movie" : "tv")) continue;
                String wn1 = PinText.norm(w.title);
                String wn2 = PinText.norm(w.titleOrig);
                if (year > 0) {
                    boolean hit = (!n1.isEmpty() && n1.equals(wn1)) || (!n2.isEmpty() && n2.equals(wn2));
                    if (!hit) continue;
                    if (!n1.isEmpty() && !wn1.isEmpty() && !n1.equals(wn1)) continue;
                    if (!n2.isEmpty() && !wn2.isEmpty() && !n2.equals(wn2)) continue;
                } else {
                    // 无年份：仅双方译名与原名均归一非空且相等时接受，避免无年份老片彻底失去本地元数据
                    if (n1.isEmpty() || n2.isEmpty() || wn1.isEmpty() || wn2.isEmpty()) continue;
                    if (!n1.equals(wn1) || !n2.equals(wn2)) continue;
                }
                if (only != null) return null; // 候选不唯一 → 不猜
                only = w;
            }
            return only;
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * v3.1.2：按 TMDB id + 媒体类型查本地库一行（IO 线程同步调用，人物页作品跳转用）。
     * TMDB movie 与 tv 是独立 ID 命名空间，必须按 channel 过滤，避免 392 个冲突 ID 跳错影片；
     * 显式确定性排序，命中返回 {@link LocalWork}，否则 null；无 schema 变更。
     */
    public static LocalWork findByTmdbId(long tmdbId, String mediaType) {
        if (tmdbId <= 0) return null;
        String where = "tv".equals(mediaType)
                ? "tmdb_id = ? AND channel IN (1,2,3)"
                : "tmdb_id = ? AND channel = 0";
        try {
            SQLiteDatabase d = getDb();
            if (d == null) return null;
            Cursor c = null;
            try {
                c = d.rawQuery("SELECT " + COLUMNS + " FROM works WHERE " + where
                                + " ORDER BY score DESC, hot_rank ASC, id ASC LIMIT 1",
                        new String[]{String.valueOf(tmdbId)});
                if (c.moveToFirst()) return readRow(c);
            } finally {
                closeQuietly(c);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 兼容旧单参调用：默认按 movie 命名空间查询。 */
    public static LocalWork findByTmdbId(long tmdbId) {
        return findByTmdbId(tmdbId, "movie");
    }

    /**
     * v3.1.30：仅补写 {@code works.poster} 空值（海报字段写回，绝不触碰身份/评分/标题列）。
     * 复用常驻的单一 {@link #DB} 连接（优先以读写方式打开，见 {@link #openDb}），
     * 不再旁开第二个读写连接，避免与只读连接争抢 SHARED 锁导致 SQLITE_BUSY；
     * 写失败记录 {@code Log.w}，不静默吞掉。
     */
    public static void updatePosterByTmdbId(final long tmdbId, final String mediaType, final String posterUrl) {
        if (tmdbId <= 0 || TextUtils.isEmpty(posterUrl)) return;
        final String url = com.github.tvbox.osc.pin.image.PosterResolver.normalizePath(posterUrl);
        if (TextUtils.isEmpty(url)) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    SQLiteDatabase d = getDb();
                    if (d == null) {
                        Log.w(TAG, "updatePoster skipped: db unavailable, tmdbId=" + tmdbId);
                        return;
                    }
                    if (!DB_WRITABLE || !d.isOpen()) {
                        Log.w(TAG, "updatePoster skipped: db readonly, tmdbId=" + tmdbId);
                        return;
                    }
                    String where = "tv".equals(mediaType)
                            ? "tmdb_id = ? AND channel IN (1,2,3)"
                            : ("movie".equals(mediaType)
                            ? "tmdb_id = ? AND channel = 0" : "tmdb_id = ?");
                    // Long 绑定（非 String），仅改 poster 空列
                    d.execSQL("UPDATE works SET poster = ? WHERE " + where
                                    + " AND (poster IS NULL OR poster = '')",
                            new Object[]{url, Long.valueOf(tmdbId)});
                } catch (Throwable th) {
                    Log.w(TAG, "updatePoster failed, tmdbId=" + tmdbId, th);
                }
            }
        });
    }

    // ---------------- 查询实现（均在 LIB_IO 上） ----------------

    private static LocalPage querySync(SQLiteDatabase d, LocalFilterQuery q) {
        LocalPage page = new LocalPage();
        page.offset = q.offset;
        ArrayList<String> args = new ArrayList<>();
        String where = q.whereClause(args);
        String whereArgs[] = args.toArray(new String[0]);

        Cursor count = null;
        try {
            count = d.rawQuery("SELECT COUNT(*) FROM works WHERE " + where, whereArgs);
            if (count.moveToFirst()) page.total = count.getInt(0);
        } finally {
            closeQuietly(count);
        }
        if (page.total <= 0) return page;

        ArrayList<String> pageArgs = new ArrayList<>(args);
        pageArgs.add(String.valueOf(Math.max(1, q.limit)));
        pageArgs.add(String.valueOf(Math.max(0, q.offset)));
        Cursor c = null;
        try {
            c = d.rawQuery("SELECT " + COLUMNS + " FROM works WHERE " + where + " ORDER BY " + q.orderBy()
                            + " LIMIT ? OFFSET ?",
                    pageArgs.toArray(new String[0]));
            while (c.moveToNext()) page.items.add(readRow(c));
        } finally {
            closeQuietly(c);
        }
        page.hasMore = q.offset + page.items.size() < page.total;
        return page;
    }

    private static final class Ranked {
        final LocalWork work;
        final int rank;

        Ranked(LocalWork work, int rank) {
            this.work = work;
            this.rank = rank;
        }
    }

    private static PinSearchResult searchSync(SQLiteDatabase d, String query, int limit, int offset) {
        PinSearchResult out = new PinSearchResult();
        out.query = query;
        final String norm = PinText.norm(query);
        if (norm.isEmpty()) return out;

        // v3.1.18：带季查询用「基名」做 LIKE 粗筛（如 现在就出发第四季 → %现在就出发%），
        // 否则标题列里「现在就出发 第4季」等写法命中不到；无季查询保持 %norm%。
        // v3.1.18-FIX：LIKE 归一用 PinText.norm（与 title_norm / orig_norm 列生成规则一致），
        // 避免 baseNorm（FilterEngine.normalizeTitle 保留《》「」等字符）导致 LIKE 漏检；
        // baseRaw 优先（保留原文），为空时退回 baseNorm。
        final SeasonTitle.Parsed parsed = SeasonTitle.parseQuery(query);
        final boolean seasonQuery = parsed.hasSeason;
        String likeNorm = norm;
        if (seasonQuery) {
            String baseRaw = parsed.baseRaw == null ? "" : parsed.baseRaw.trim();
            String baseLike = PinText.norm(baseRaw.isEmpty() ? parsed.baseNorm : baseRaw);
            if (baseLike.isEmpty()) baseLike = PinText.norm(parsed.baseNorm);
            if (!baseLike.isEmpty()) likeNorm = baseLike;
        }
        String like = "%" + likeNorm + "%";
        // v3.1.1 审查 I4：短查询放宽候选上限，且按「短标题优先」截断（完全相等/前缀命中天然靠前），
        // 之后仍由 Java 侧 strictTitleMatch 过滤 + rank/score 重排，最后按 offset/limit 分页。
        int cap = likeNorm.length() <= 2 ? SEARCH_CANDIDATE_LIMIT_SHORT : SEARCH_CANDIDATE_LIMIT;
        List<LocalWork> candidates = new ArrayList<>();
        Cursor c = null;
        try {
            c = d.rawQuery("SELECT " + COLUMNS + " FROM works WHERE title_norm LIKE ? OR orig_norm LIKE ? "
                            + "ORDER BY COALESCE(length(title_norm), 99999) ASC, score DESC, hot_rank ASC LIMIT ?",
                    new String[]{like, like, String.valueOf(cap)});
            while (c.moveToNext()) candidates.add(readRow(c));
        } finally {
            closeQuietly(c);
        }

        final List<Ranked> ranked = new ArrayList<>();
        for (LocalWork w : candidates) {
            // strictTitleMatch 已季感知：带季查询严格按季号一致匹配，无季查询保持原逻辑
            boolean hit = FilterEngine.strictTitleMatch(query, w.title)
                    || FilterEngine.strictTitleMatch(query, w.titleOrig);
            if (!hit) continue;
            String tn = PinText.norm(w.title);
            String on = PinText.norm(w.titleOrig);
            int rank = 1;
            if (seasonQuery) {
                // 带季：归一标题与查询归一完全相同（含基名+季号，无多余修饰）给 rank 3，基名前缀给 2
                // （前缀比对用 PinText 归一的基名 likeNorm，与 tn/on 同源）
                if (seasonExactTitle(query, parsed, w.title) || seasonExactTitle(query, parsed, w.titleOrig)) rank = 3;
                else if (tn.startsWith(likeNorm) || (!on.isEmpty() && on.startsWith(likeNorm))) rank = 2;
            } else {
                if (norm.equals(tn) || (!on.isEmpty() && norm.equals(on))) rank = 3;
                else if (tn.startsWith(norm) || (!on.isEmpty() && on.startsWith(norm))) rank = 2;
            }
            ranked.add(new Ranked(w, rank));
        }
        Collections.sort(ranked, new Comparator<Ranked>() {
            @Override
            public int compare(Ranked a, Ranked b) {
                if (a.rank != b.rank) return b.rank - a.rank;
                if (a.work.score != b.work.score) return a.work.score > b.work.score ? -1 : 1;
                if (a.work.hotRank != b.work.hotRank) return a.work.hotRank - b.work.hotRank;
                if (a.work.id == b.work.id) return 0;
                return a.work.id < b.work.id ? -1 : 1;
            }
        });

        int total = ranked.size();
        for (Ranked r : ranked) {
            if (r.rank == 3) out.exactCount++;
        }
        out.titleCount = total - out.exactCount;
        int from = Math.max(0, offset);
        int size = limit <= 0 ? 20 : limit;
        int to = Math.min(total, from + size);
        for (int i = from; i < to; i++) out.works.add(ranked.get(i).work.toPinWork());
        out.hasMore = to < total;
        out.nextOffset = to;
        return out;
    }

    /**
     * v3.1.18：带季「精确命中」判定——归一标题等于查询归一标题，或等于「基名 + 季号」的常见归一形态
     * （{@code 现在就出发4 / 现在就出发第4季 / 现在就出发s04 / 现在就出发season4}）。
     */
    private static boolean seasonExactTitle(String query, SeasonTitle.Parsed parsed, String title) {
        if (title == null || title.isEmpty() || parsed == null) return false;
        String tn = PinText.norm(title);
        if (tn.isEmpty()) return false;
        String qn = PinText.norm(query);
        if (tn.equals(qn)) return true;
        // 基名用 PinText.norm 归一（与 title_norm / tn 同源），避免 baseNorm 里的《》「」等字符导致漏判
        String rawBase = parsed.baseRaw == null ? "" : parsed.baseRaw.trim();
        String base = PinText.norm(rawBase.isEmpty() ? parsed.baseNorm : rawBase);
        if (base.isEmpty()) base = PinText.norm(parsed.baseNorm);
        if (base.isEmpty()) return false;
        int s = parsed.season;
        return tn.equals(base + s)
                || tn.equals(base + "第" + s + "季")
                || tn.equals(base + s + "季")
                || tn.equals(base + "s" + s)
                || tn.equals(base + "s0" + s)
                || tn.equals(base + "season" + s);
    }

    private static LocalWork readRow(Cursor c) {
        LocalWork w = new LocalWork();
        w.id = c.getLong(0);
        w.tmdbId = c.getLong(1);
        w.channel = c.getInt(2);
        w.title = c.getString(3) == null ? "" : c.getString(3);
        w.titleOrig = c.getString(4) == null ? "" : c.getString(4);
        w.year = c.getInt(5);
        // 位图按 long 读取再截断，避免高位（bit31）溢出成负数
        w.genresMask = (int) c.getLong(6);
        w.countryMask = (int) c.getLong(7);
        w.score = c.getDouble(8);
        w.voteAvg = c.getDouble(9);
        w.douban = c.getDouble(10);
        w.poster = c.getString(11) == null ? "" : c.getString(11);
        w.hotRank = c.getInt(12);
        return w;
    }

    private static void postPage(final Callback cb, final LocalPage page, final Throwable err) {
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (cb != null) cb.onPage(page, err);
            }
        });
    }

    // ---------------- 安装 / 只读打开 ----------------

    /** 懒打开（串行），失败重试 1 次后置 FAILED。只能在 IO 线程调用。 */
    private static SQLiteDatabase getDb() {
        SQLiteDatabase d = DB;
        if (d != null && d.isOpen()) return d;
        synchronized (LOCK) {
            d = DB;
            if (d != null && d.isOpen()) return d;
            if (FAILED) return null;
            if (!PinConfig.localLibraryEnabled()) return null;
            Context ctx = APP;
            if (ctx == null) return null;
            return openLocked(ctx);
        }
    }

    private static SQLiteDatabase openLocked(Context ctx) {
        File dir = new File(ctx.getFilesDir(), DIR_NAME);
        File dbFile = new File(dir, DB_NAME);
        File tmpFile = new File(dir, DB_NAME + ".tmp");
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (!dir.exists()) dir.mkdirs();
                boolean needInstall = !dbFile.exists() || dbFile.length() <= 0 || !versionMatches(ctx);
                if (!needInstall) {
                    SQLiteDatabase d = openDb(dbFile);
                    if (d != null) {
                        if (d.getVersion() == SCHEMA_VERSION) {
                            DB = d;
                            FAILED = false;
                            readInfo(d);
                            return d;
                        }
                        closeQuietly(d);
                        DB_WRITABLE = false;
                        deleteQuietly(dbFile);
                        deleteQuietly(versionFile(ctx));
                        needInstall = true;
                    }
                }
                if (needInstall) {
                    install(ctx, dir, dbFile);
                    SQLiteDatabase d = openDb(dbFile);
                    if (d == null) throw new IOException("open db failed");
                    if (d.getVersion() != SCHEMA_VERSION) {
                        closeQuietly(d);
                        throw new IOException("schema version mismatch");
                    }
                    DB = d;
                    FAILED = false;
                    readInfo(d);
                    return d;
                }
                throw new IOException("readonly db unavailable");
            } catch (Throwable th) {
                Log.w(TAG, "open attempt " + attempt + " failed: " + th);
                deleteQuietly(dbFile);
                deleteQuietly(tmpFile);
                deleteQuietly(versionFile(ctx));
                if (attempt == 1) {
                    FAILED = true;
                    INFO = "内置库不可用";
                }
            }
        }
        return null;
    }

    /**
     * 单一常驻连接：优先 {@code OPEN_READWRITE}（支持海报空列写回）；
     * 文件系统只读等场景回落 {@code OPEN_READONLY} 并置 {@link #DB_WRITABLE=false}。
     */
    private static SQLiteDatabase openDb(File f) {
        try {
            SQLiteDatabase d = SQLiteDatabase.openDatabase(f.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READWRITE);
            DB_WRITABLE = true;
            return d;
        } catch (Throwable rwErr) {
            try {
                SQLiteDatabase d = SQLiteDatabase.openDatabase(f.getAbsolutePath(), null,
                        SQLiteDatabase.OPEN_READONLY);
                DB_WRITABLE = false;
                Log.w(TAG, "open readonly fallback: " + rwErr.getMessage());
                return d;
            } catch (Throwable roErr) {
                DB_WRITABLE = false;
                return null;
            }
        }
    }

    /** 解压 assets → .tmp → 原子 rename；成功后写版本标记。 */
    private static void install(Context ctx, File dir, File dbFile) throws IOException {
        File tmp = new File(dir, DB_NAME + ".tmp");
        try {
            copyAssetTo(ctx, tmp);
            if (tmp.length() <= 0) throw new IOException("asset empty");
            if (dbFile.exists()) dbFile.delete();
            if (!tmp.renameTo(dbFile)) throw new IOException("rename tmp -> db failed");
            writeVersion(ctx);
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    /**
     * 把内置库从 assets 复制到 {@code dst}：优先 {@code pinlib.db.gz}（gzip 流），
     * 找不到时回落 {@code pinlib.db}（AGP 已把 .gz 资产自动解压的情形）。
     * 两种情形都按魔数判断是否再套一层 {@link GZIPInputStream}，保证结果一定是明文 SQLite。
     */
    private static void copyAssetTo(Context ctx, File dst) throws IOException {
        IOException gzErr = null;
        InputStream in = null;
        try {
            in = ctx.getAssets().open(ASSET_NAME);
        } catch (IOException e) {
            gzErr = e;
        }
        if (in == null) {
            try {
                in = ctx.getAssets().open(ASSET_NAME_PLAIN);
            } catch (IOException e) {
                throw gzErr != null ? gzErr : e;
            }
        }
        InputStream src = null;
        try {
            BufferedInputStream bis = new BufferedInputStream(in, 16 * 1024);
            bis.mark(2);
            int b0 = bis.read();
            int b1 = bis.read();
            bis.reset();
            if (b0 == 0x1f && b1 == 0x8b) {
                src = new GZIPInputStream(bis, 32 * 1024);
            } else {
                src = bis;
            }
            FileOutputStream out = new FileOutputStream(dst);
            try {
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = src.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                out.flush();
            } finally {
                closeQuietly(out);
            }
        } finally {
            closeQuietly(src);
            closeQuietly(in);
        }
    }

    private static String versionToken() {
        String name = "";
        int code = 0;
        try {
            name = BuildConfig.VERSION_NAME;
            code = BuildConfig.VERSION_CODE;
        } catch (Throwable ignored) {
        }
        return name + "|" + code;
    }

    private static File versionFile(Context ctx) {
        return new File(new File(ctx.getFilesDir(), DIR_NAME), VERSION_FILE);
    }

    private static boolean versionMatches(Context ctx) {
        File f = versionFile(ctx);
        if (!f.exists()) return false;
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            byte[] buf = new byte[64];
            int n = fis.read(buf);
            if (n <= 0) return false;
            String s = new String(buf, 0, n, "UTF-8").trim();
            return versionToken().equals(s);
        } catch (Throwable th) {
            return false;
        } finally {
            closeQuietly(fis);
        }
    }

    private static void writeVersion(Context ctx) {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(versionFile(ctx));
            fos.write(versionToken().getBytes("UTF-8"));
            fos.flush();
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(fos);
        }
    }

    private static void readInfo(SQLiteDatabase d) {
        String mapping = "";
        String total = "";
        String generatedAt = "";
        Cursor c = null;
        try {
            c = d.rawQuery("SELECT k, v FROM meta", null);
            while (c.moveToNext()) {
                String k = c.getString(0);
                String v = c.isNull(1) ? "" : c.getString(1);
                if ("mapping_version".equals(k)) mapping = v;
                else if ("total".equals(k)) total = v;
                else if ("generated_at".equals(k)) generatedAt = v;
            }
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(c);
        }
        if (!TextUtils.isEmpty(generatedAt) && generatedAt.length() > 10) {
            generatedAt = generatedAt.substring(0, 10);
        }
        StringBuilder sb = new StringBuilder("内置库 v");
        sb.append(TextUtils.isEmpty(mapping) ? "?" : mapping);
        if (!TextUtils.isEmpty(total)) sb.append(" · ").append(total).append(" 条");
        if (!TextUtils.isEmpty(generatedAt)) sb.append(" · 生成 ").append(generatedAt);
        INFO = sb.toString();
        if (!TextUtils.isEmpty(mapping) && !String.valueOf(TmdbGenreZh.MAPPING_VERSION).equals(mapping)) {
            Log.w(TAG, "mapping_version mismatch: db=" + mapping + " app=" + TmdbGenreZh.MAPPING_VERSION);
        }
    }

    private static void deleteQuietly(File f) {
        try {
            if (f != null && f.exists()) f.delete();
        } catch (Throwable ignored) {
        }
    }

    private static void closeQuietly(Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Throwable ignored) {
        }
    }

    private static void closeQuietly(Cursor c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Throwable ignored) {
        }
    }

    private static void closeQuietly(SQLiteDatabase d) {
        if (d == null) return;
        try {
            d.close();
        } catch (Throwable ignored) {
        }
    }
}
