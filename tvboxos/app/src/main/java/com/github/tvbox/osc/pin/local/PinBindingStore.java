package com.github.tvbox.osc.pin.local;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.TextUtils;

import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;

import java.io.File;

/**
 * v3.1.26：同名不同版本作品的本地片源绑定表。
 *
 * <p>独立可写 SQLite 库 {@code files/pinbind/bindings.db}，<b>绝不</b>写入只读的
 * {@link LocalLibrary} 数据库（其版本变更会删库重建）。所有建表/读写只在
 * {@link PinConfig#LIB_IO} 串行执行，任何异常一律吞掉并降级为「无绑定」，不影响播放。</p>
 *
 * <pre>
 * work_version(identity_key PK, media_type, tmdb_id, chosen_year,
 *              chosen_vod_id, chosen_source_key, updated_at, expire_at)
 * source_binding(identity_key, source_key, vod_id, year, vod_name,
 *                confidence, verified_at, expire_at, PK(identity_key, source_key))
 * identity_key = mediaType:tmdbId（tmdbId&lt;=0 时退化为 name:&lt;mediaType&gt;:&lt;norm&gt;:&lt;year&gt;，仅用于本机源绑定）
 * TTL = 90 天；过期行视为未命中。
 * </pre>
 */
public final class PinBindingStore {

    public static final long TTL_MS = 90L * 24L * 60L * 60L * 1000L;

    private static final String DIR_NAME = "pinbind";
    private static final String DB_NAME = "bindings.db";
    private static final Object LOCK = new Object();
    private static volatile SQLiteDatabase DB;
    private static volatile boolean FAILED;

    private PinBindingStore() {
    }

    /** 幂等初始化（可在 Application.onCreate 调用；失败时静默降级）。 */
    public static void init(Context ctx) {
        if (ctx == null) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                getDb();
            }
        });
    }

    /** v3.1.26 S4：身份主键优先 mediaType:tmdbId；无权威 id 时追加 mediaType 段仅作本机源绑定。 */
    public static String identityKey(String mediaType, long tmdbId, String name, int year) {
        String mt = "tv".equals(mediaType) ? "tv" : ("movie".equals(mediaType) ? "movie" : "unknown");
        if (tmdbId > 0) return mt + ":" + tmdbId;
        return "name:" + mt + ":" + PinText.norm(name) + ":" + Math.max(0, year);
    }

    public interface Callback<T> {
        void onResult(T value);
    }

    public static final class Version {
        public String identityKey = "";
        public String mediaType = "";
        public long tmdbId;
        public int chosenYear;
        public String chosenVodId = "";
        public String chosenSourceKey = "";
        public long updatedAt;
        public long expireAt;

        public boolean valid() {
            return !TextUtils.isEmpty(identityKey) && !TextUtils.isEmpty(chosenVodId)
                    && !TextUtils.isEmpty(chosenSourceKey)
                    && expireAt > System.currentTimeMillis();
        }
    }

    public static final class Binding {
        public String identityKey = "";
        public String sourceKey = "";
        public String vodId = "";
        public int year;
        public String vodName = "";
        public int confidence;
        public long verifiedAt;
        public long expireAt;

        public boolean valid() {
            return !TextUtils.isEmpty(identityKey) && !TextUtils.isEmpty(sourceKey)
                    && !TextUtils.isEmpty(vodId) && expireAt > System.currentTimeMillis();
        }
    }

    // ---------------- 对外 API（回调均在主线程；读写均在 LIB_IO） ----------------

    public static void getVersion(String identityKey, Callback<Version> cb) {
        if (TextUtils.isEmpty(identityKey)) {
            postResult(cb, null);
            return;
        }
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                final Version v = getVersionSync(identityKey);
                postResult(cb, v);
            }
        });
    }

    public static void getBinding(String identityKey, String sourceKey, Callback<Binding> cb) {
        if (TextUtils.isEmpty(identityKey) || TextUtils.isEmpty(sourceKey)) {
            postResult(cb, null);
            return;
        }
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                final Binding b = getBindingSync(identityKey, sourceKey);
                postResult(cb, b);
            }
        });
    }

    public static void saveVersion(final Version version) {
        if (version == null || TextUtils.isEmpty(version.identityKey)
                || TextUtils.isEmpty(version.chosenVodId)) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    SQLiteDatabase d = getDb();
                    if (d == null) return;
                    long now = System.currentTimeMillis();
                    version.updatedAt = now;
                    version.expireAt = now + TTL_MS;
                    d.execSQL("INSERT OR REPLACE INTO work_version("
                                    + "identity_key,media_type,tmdb_id,chosen_year,chosen_vod_id,"
                                    + "chosen_source_key,updated_at,expire_at) VALUES(?,?,?,?,?,?,?,?)",
                            new Object[]{version.identityKey, safe(version.mediaType), version.tmdbId,
                                    version.chosenYear, version.chosenVodId, safe(version.chosenSourceKey),
                                    version.updatedAt, version.expireAt});
                    purgeExpired(d, now);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static void saveBinding(final Binding binding) {
        if (binding == null || TextUtils.isEmpty(binding.identityKey)
                || TextUtils.isEmpty(binding.sourceKey) || TextUtils.isEmpty(binding.vodId)) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    SQLiteDatabase d = getDb();
                    if (d == null) return;
                    long now = System.currentTimeMillis();
                    binding.verifiedAt = now;
                    binding.expireAt = now + TTL_MS;
                    d.execSQL("INSERT OR REPLACE INTO source_binding("
                                    + "identity_key,source_key,vod_id,year,vod_name,confidence,"
                                    + "verified_at,expire_at) VALUES(?,?,?,?,?,?,?,?)",
                            new Object[]{binding.identityKey, binding.sourceKey, binding.vodId,
                                    binding.year, safe(binding.vodName), binding.confidence,
                                    binding.verifiedAt, binding.expireAt});
                    purgeExpired(d, now);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /**
     * v3.1.26 S4/S6：sourceKey 非空时只删该源绑定、保留 work_version 用户版本锚；
     * sourceKey 为空时清除该身份版本锚与全部源绑定（用于绑定源失效时的整体重建）。
     */
    public static void invalidate(final String identityKey, final String sourceKey) {
        if (TextUtils.isEmpty(identityKey)) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    SQLiteDatabase d = getDb();
                    if (d == null) return;
                    if (TextUtils.isEmpty(sourceKey)) {
                        d.delete("work_version", "identity_key = ?", new String[]{identityKey});
                        d.delete("source_binding", "identity_key = ?", new String[]{identityKey});
                    } else {
                        d.delete("source_binding", "identity_key = ? AND source_key = ?",
                                new String[]{identityKey, sourceKey});
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /**
     * v3.1.29 S2：仅删除该身份的 work_version 版本锚，保留已正确点选的 source_binding，
     * 用于错版年份复核失败时清锚回落常规匹配，避免误删正确源绑定。
     */
    public static void invalidateVersion(final String identityKey) {
        if (TextUtils.isEmpty(identityKey)) return;
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    SQLiteDatabase d = getDb();
                    if (d != null) {
                        d.delete("work_version", "identity_key = ?", new String[]{identityKey});
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 供「清除缓存」可选调用。 */
    public static void clearAll() {
        PinConfig.LIB_IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    SQLiteDatabase d = getDb();
                    if (d == null) return;
                    d.delete("work_version", null, null);
                    d.delete("source_binding", null, null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    // ---------------- 内部同步实现（仅 LIB_IO 调用） ----------------

    private static Version getVersionSync(String identityKey) {
        Cursor c = null;
        try {
            SQLiteDatabase d = getDb();
            if (d == null) return null;
            c = d.rawQuery("SELECT media_type,tmdb_id,chosen_year,chosen_vod_id,"
                            + "chosen_source_key,updated_at,expire_at FROM work_version "
                            + "WHERE identity_key = ? LIMIT 1", new String[]{identityKey});
            if (!c.moveToFirst()) return null;
            Version v = new Version();
            v.identityKey = identityKey;
            v.mediaType = str(c, 0);
            v.tmdbId = c.getLong(1);
            v.chosenYear = c.getInt(2);
            v.chosenVodId = str(c, 3);
            v.chosenSourceKey = str(c, 4);
            v.updatedAt = c.getLong(5);
            v.expireAt = c.getLong(6);
            return v.valid() ? v : null;
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(c);
        }
        return null;
    }

    private static Binding getBindingSync(String identityKey, String sourceKey) {
        Cursor c = null;
        try {
            SQLiteDatabase d = getDb();
            if (d == null) return null;
            c = d.rawQuery("SELECT vod_id,year,vod_name,confidence,verified_at,expire_at "
                            + "FROM source_binding WHERE identity_key = ? AND source_key = ? LIMIT 1",
                    new String[]{identityKey, sourceKey});
            if (!c.moveToFirst()) return null;
            Binding b = new Binding();
            b.identityKey = identityKey;
            b.sourceKey = sourceKey;
            b.vodId = str(c, 0);
            b.year = c.getInt(1);
            b.vodName = str(c, 2);
            b.confidence = c.getInt(3);
            b.verifiedAt = c.getLong(4);
            b.expireAt = c.getLong(5);
            return b.valid() ? b : null;
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(c);
        }
        return null;
    }

    private static <T> void postResult(Callback<T> cb, T value) {
        if (cb == null) return;
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(value);
            }
        });
    }

    private static SQLiteDatabase getDb() {
        SQLiteDatabase d = DB;
        if (d != null && d.isOpen()) return d;
        if (FAILED) return null;
        synchronized (LOCK) {
            d = DB;
            if (d != null && d.isOpen()) return d;
            if (FAILED) return null;
            try {
                Context ctx = App.getInstance();
                if (ctx == null) return null;
                File dir = new File(ctx.getFilesDir(), DIR_NAME);
                if (!dir.exists() && !dir.mkdirs()) return null;
                d = SQLiteDatabase.openOrCreateDatabase(new File(dir, DB_NAME), null);
                d.execSQL("CREATE TABLE IF NOT EXISTS work_version("
                        + "identity_key TEXT PRIMARY KEY, media_type TEXT, tmdb_id INTEGER, "
                        + "chosen_year INTEGER, chosen_vod_id TEXT, chosen_source_key TEXT, "
                        + "updated_at INTEGER, expire_at INTEGER)");
                d.execSQL("CREATE TABLE IF NOT EXISTS source_binding("
                        + "identity_key TEXT, source_key TEXT, vod_id TEXT, year INTEGER, "
                        + "vod_name TEXT, confidence INTEGER, verified_at INTEGER, expire_at INTEGER, "
                        + "PRIMARY KEY(identity_key, source_key))");
                DB = d;
                FAILED = false;
                purgeExpired(d, System.currentTimeMillis());
                return d;
            } catch (Throwable th) {
                FAILED = true;
                closeQuietly(d);
                DB = null;
                return null;
            }
        }
    }

    private static void purgeExpired(SQLiteDatabase d, long now) {
        try {
            d.delete("work_version", "expire_at <= ?", new String[]{String.valueOf(now)});
            d.delete("source_binding", "expire_at <= ?", new String[]{String.valueOf(now)});
        } catch (Throwable ignored) {
        }
    }

    private static String str(Cursor c, int idx) {
        String s = c.getString(idx);
        return s == null ? "" : s;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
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
