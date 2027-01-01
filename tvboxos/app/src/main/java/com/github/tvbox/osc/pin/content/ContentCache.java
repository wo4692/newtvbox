package com.github.tvbox.osc.pin.content;

import android.content.Context;
import android.text.TextUtils;

import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.util.MD5;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内容库只读结果缓存：内存 LRU + 磁盘 30min TTL。
 *
 * <p>网络失败或服务端返回 {@code ready:false} 时，调用方可通过 {@link #snapshot(String)}
 * 取回未过期的历史快照（不写负缓存）。磁盘目录位于应用私有 cacheDir，随「清数据」自动清除。</p>
 */
public final class ContentCache {

    public static final long TTL_MS = 30L * 60L * 1000L;
    private static final int MEM_MAX = 32;
    /** 审查 #7：磁盘缓存最多 64 个文件 / 16MB，按 lastModified LRU 清理，防止筛选 JSON 无限增长。 */
    private static final int DISK_MAX_FILES = 64;
    private static final long DISK_MAX_BYTES = 16L * 1024L * 1024L;
    private static final String DIR = "own_content";

    private static final Map<String, CacheEntry> MEM = new LinkedHashMap<String, CacheEntry>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
            return size() > MEM_MAX;
        }
    };

    private static final class CacheEntry {
        final JSONObject data;
        final long savedAt;

        CacheEntry(JSONObject data, long savedAt) {
            this.data = data;
            this.savedAt = savedAt;
        }
    }

    private ContentCache() {
    }

    public static void put(String key, JSONObject data) {
        if (TextUtils.isEmpty(key) || data == null) return;
        long now = System.currentTimeMillis();
        synchronized (MEM) {
            MEM.put(key, new CacheEntry(data, now));
        }
        File file = fileOf(key);
        if (file == null) return;
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(file, false),
                    Charset.forName("UTF-8"));
            try {
                w.write(data.toString());
            } finally {
                w.close();
            }
        } catch (Throwable ignored) {
        }
        pruneDisk(file);
    }

    /** 按「过期 → 文件数 → 总字节」顺序清理最旧缓存，永不删当前刚写入的文件。 */
    private static void pruneDisk(File justWritten) {
        File dir = dir();
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                long diff = a.lastModified() - b.lastModified();
                return diff < 0 ? -1 : (diff > 0 ? 1 : 0);
            }
        });
        long now = System.currentTimeMillis();
        long total = 0L;
        for (File f : files) {
            if (f.isFile()) total += f.length();
        }
        int count = files.length;
        for (File f : files) {
            if (!f.isFile() || f.equals(justWritten)) continue;
            boolean expired = now - f.lastModified() > TTL_MS;
            if (!expired && count <= DISK_MAX_FILES && total <= DISK_MAX_BYTES) break;
            long len = f.length();
            if (f.delete()) {
                count--;
                total -= len;
            }
        }
    }

    /** 仅取 30 分钟内的有效缓存。 */
    public static JSONObject get(String key) {
        return read(key);
    }

    /** 网络失败 / ready:false 时取历史快照（仍受 30 分钟 TTL 约束）。 */
    public static JSONObject snapshot(String key) {
        return read(key);
    }

    public static boolean isFresh(String key) {
        return read(key) != null;
    }

    public static void clear() {
        synchronized (MEM) {
            MEM.clear();
        }
        File dir = dir();
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            try {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    private static JSONObject read(String key) {
        if (TextUtils.isEmpty(key)) return null;
        long now = System.currentTimeMillis();
        synchronized (MEM) {
            CacheEntry e = MEM.get(key);
            if (e != null && e.data != null && now - e.savedAt <= TTL_MS) return e.data;
        }
        File file = fileOf(key);
        if (file == null || !file.exists()) return null;
        if (now - file.lastModified() > TTL_MS) return null;
        try {
            InputStreamReader r = new InputStreamReader(new FileInputStream(file),
                    Charset.forName("UTF-8"));
            String text;
            try {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int n;
                while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
                text = sb.toString();
            } finally {
                r.close();
            }
            if (TextUtils.isEmpty(text)) return null;
            JSONObject obj = new JSONObject(text);
            synchronized (MEM) {
                MEM.put(key, new CacheEntry(obj, file.lastModified()));
            }
            return obj;
        } catch (Throwable th) {
            return null;
        }
    }

    private static File dir() {
        Context ctx = App.getInstance();
        if (ctx == null) return null;
        return new File(ctx.getCacheDir(), DIR);
    }

    private static File fileOf(String key) {
        File dir = dir();
        if (dir == null) return null;
        return new File(dir, MD5.string2MD5(key) + ".json");
    }
}
