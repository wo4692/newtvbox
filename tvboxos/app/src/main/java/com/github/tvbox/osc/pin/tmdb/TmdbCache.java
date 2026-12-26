package com.github.tvbox.osc.pin.tmdb;

import android.text.TextUtils;

import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.util.MD5;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.Scanner;

/**
 * TMDB 响应文件缓存：{@code filesDir/tmdb/<md5>.json}，mtime 30 天过期。
 * 只缓存原始 JSON 文本，不缓存失败结果。
 *
 * <p>审查 I8：写入先落临时文件再 {@code renameTo} 原子替换；每次写入顺带做容量/过期清理
 * （最多保留 {@link #MAX_FILES} 个文件，过期文件优先删）。</p>
 */
public final class TmdbCache {

    private static final long TTL_MS = 30L * 24L * 60L * 60L * 1000L;
    /** 缓存文件数上限（每个约 2–20KB，300 个 ≈ 数 MB 以内）。 */
    private static final int MAX_FILES = 300;
    /** 每 N 次写入才做一次清理，避免每次写入都遍历目录。 */
    private static final int CLEAN_EVERY = 20;
    private static int putCount = 0;

    private TmdbCache() {
    }

    private static File dir() {
        File d = new File(App.getInstance().getFilesDir(), "tmdb");
        if (!d.exists()) {
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        }
        return d;
    }

    private static File fileOf(String key) {
        String name = MD5.string2MD5(key == null ? "" : key);
        return new File(dir(), name + ".json");
    }

    public static String get(String key) {
        try {
            File f = fileOf(key);
            if (!f.exists() || f.length() <= 0) return null;
            long age = System.currentTimeMillis() - f.lastModified();
            if (age > TTL_MS) return null;
            FileInputStream in = new FileInputStream(f);
            Scanner scanner = new Scanner(in, "UTF-8").useDelimiter("\\A");
            String text = scanner.hasNext() ? scanner.next() : "";
            try {
                scanner.close();
            } catch (Throwable ignored) {
            }
            in.close();
            return TextUtils.isEmpty(text) ? null : text;
        } catch (Throwable th) {
            return null;
        }
    }

    public static void put(String key, String json) {
        if (TextUtils.isEmpty(json)) return;
        File temp = null;
        FileOutputStream out = null;
        try {
            File f = fileOf(key);
            temp = new File(f.getParentFile(), f.getName() + ".tmp");
            out = new FileOutputStream(temp, false);
            Writer writer = new OutputStreamWriter(out, "UTF-8");
            writer.write(json);
            writer.flush();
            try {
                out.getFD().sync();
            } catch (Throwable ignored) {
            }
            out.close();
            out = null;
            if (!temp.renameTo(f)) {
                // rename 失败（极少见）：退化为直接覆盖原文件
                FileOutputStream direct = new FileOutputStream(f, false);
                Writer w2 = new OutputStreamWriter(direct, "UTF-8");
                w2.write(json);
                w2.flush();
                direct.close();
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        } catch (Throwable ignored) {
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable ignored) {
                }
            }
            if (temp != null && temp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        }
        maybeCleanup();
    }

    /** 容量 / 过期清理（审查 I8）。 */
    private static void maybeCleanup() {
        try {
            synchronized (TmdbCache.class) {
                putCount++;
                if (putCount < CLEAN_EVERY) return;
                putCount = 0;
            }
            prune();
        } catch (Throwable ignored) {
        }
    }

    /** 删除过期文件；仍超出 {@link #MAX_FILES} 时按 mtime 从旧到新删除。 */
    public static void prune() {
        try {
            File d = dir();
            File[] files = d.listFiles();
            if (files == null) return;
            long now = System.currentTimeMillis();
            int alive = 0;
            for (File f : files) {
                if (f == null || !f.isFile()) continue;
                if (f.getName().endsWith(".tmp")) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                    continue;
                }
                if (now - f.lastModified() > TTL_MS) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                    continue;
                }
                alive++;
            }
            if (alive <= MAX_FILES) return;
            // 仍超限：重新收集后按 mtime 升序删最旧的
            File[] rest = d.listFiles();
            if (rest == null) return;
            java.util.ArrayList<File> list = new java.util.ArrayList<>();
            for (File f : rest) {
                if (f != null && f.isFile() && f.getName().endsWith(".json")) list.add(f);
            }
            java.util.Collections.sort(list, new java.util.Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    long ma = a == null ? 0L : a.lastModified();
                    long mb = b == null ? 0L : b.lastModified();
                    return ma < mb ? -1 : (ma > mb ? 1 : 0);
                }
            });
            int remove = list.size() - MAX_FILES;
            for (int i = 0; i < remove && i < list.size(); i++) {
                //noinspection ResultOfMethodCallIgnored
                list.get(i).delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public static void clear() {
        try {
            File d = dir();
            File[] files = d.listFiles();
            if (files == null) return;
            for (File f : files) {
                if (f != null && f.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
