package com.github.tvbox.osc.pin.api;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.model.PinFilterQuery;
import com.github.tvbox.osc.pin.model.PinFilterResult;
import com.github.tvbox.osc.pin.model.PinGenreDictionary;
import com.github.tvbox.osc.pin.model.PinGenreOption;
import com.github.tvbox.osc.pin.model.PinSearchResult;
import com.github.tvbox.osc.pin.model.PinWorkDetail;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 片库数据入口：统一在 {@link PinConfig#IO} 线程发起请求，回调切回主线程。
 * 题材字典做内存 + Hawk（7 天 TTL）二级缓存，失败时回落旧缓存。
 */
public final class PinRepository {

    public interface SearchCallback {
        void onResult(PinSearchResult result, PinException error);
    }

    public interface FilterCallback {
        void onResult(PinFilterResult result, PinException error);
    }

    public interface DetailCallback {
        void onResult(PinWorkDetail detail, PinException error);
    }

    public interface GenreCallback {
        void onResult(List<PinGenreOption> genres, boolean fromCache, PinException error);
    }

    private static final long GENRE_TTL_MS = 7L * 24L * 60L * 60L * 1000L;

    private static final class GenreEntry {
        final List<PinGenreOption> items;
        final long ts;

        GenreEntry(List<PinGenreOption> items, long ts) {
            this.items = items;
            this.ts = ts;
        }
    }

    private static final HashMap<String, GenreEntry> MEM_GENRES = new HashMap<>();

    private PinRepository() {
    }

    /** 片库 Base 变更后调用：清空内存缓存（Hawk 字典缓存保留，供新地址失败时兜底）。 */
    public static void clearMemoryCache() {
        synchronized (MEM_GENRES) {
            MEM_GENRES.clear();
        }
    }

    public static void search(final String q, final int limit, final int offset, final SearchCallback cb) {
        // 审查 Q1：空串 / 纯符号（归一化后为空）一律不发请求，直接回调空结果
        if (TextUtils.isEmpty(q) || PinText.norm(q).isEmpty()) {
            if (cb != null) postSearch(cb, emptySearch(), new PinException("请输入关键词", false, 0));
            return;
        }
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final PinSearchResult result = PinApiService.search(q, limit, offset);
                    postSearch(cb, result, null);
                } catch (final PinException e) {
                    postSearch(cb, null, e);
                } catch (final Throwable th) {
                    postSearch(cb, null, new PinException("搜索失败，请稍后重试", false, 0));
                }
            }
        });
    }

    public static void filter(final PinFilterQuery query, final FilterCallback cb) {
        final PinFilterQuery q = query == null ? new PinFilterQuery() : query;
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final PinFilterResult result = PinApiService.filter(q);
                    PinConfig.MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onResult(result, null);
                        }
                    });
                } catch (final PinException e) {
                    PinConfig.MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onResult(null, e);
                        }
                    });
                } catch (final Throwable th) {
                    PinConfig.MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onResult(null, new PinException("筛选失败，请稍后重试", false, 0));
                        }
                    });
                }
            }
        });
    }

    public static void detail(final long id, final DetailCallback cb) {
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final PinWorkDetail detail = PinApiService.detail(id);
                    PinConfig.MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onResult(detail, detail == null
                                    ? new PinException("详情为空", false, 0) : null);
                        }
                    });
                } catch (final PinException e) {
                    PinConfig.MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onResult(null, e);
                        }
                    });
                } catch (final Throwable th) {
                    PinConfig.MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onResult(null, new PinException("详情获取失败，请稍后重试", false, 0));
                        }
                    });
                }
            }
        });
    }

    /**
     * 拉取频道题材字典（审查 I2：内存 → Hawk TTL(7 天) → 网络，不要每次强制网络）。
     * 电影走 /v1/meta/filter-options（中文题材名），剧集/综艺/动画走 /v1/works/options（数字 ID）。
     *
     * @param forceRefresh true 时跳过内存/Hawk 缓存强制重新拉取（默认调用传 false）
     */
    public static void genres(final String channel, final boolean forceRefresh, final GenreCallback cb) {
        final String ch = PinConfig.normalizeChannel(channel);
        if (!forceRefresh) {
            GenreEntry mem = getMemGenre(ch);
            if (mem != null && isFresh(mem.ts) && mem.items != null && !mem.items.isEmpty()) {
                if (cb != null) cb.onResult(new ArrayList<>(mem.items), true, null);
                return;
            }
            GenreEntry hawk = loadGenreEntryFromHawk(ch);
            if (hawk != null && isFresh(hawk.ts) && hawk.items != null && !hawk.items.isEmpty()) {
                putMemGenre(ch, hawk.items, hawk.ts);
                if (cb != null) cb.onResult(new ArrayList<>(hawk.items), true, null);
                return;
            }
        }
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    List<PinGenreOption> list = PinConfig.isMovieChannel(ch)
                            ? PinApiService.movieGenres() : PinApiService.worksOptions(ch);
                    if (list == null || list.isEmpty()) {
                        throw new PinException("题材字典为空", true, 0);
                    }
                    final List<PinGenreOption> result = list;
                    saveGenre(ch, result, System.currentTimeMillis());
                    PinConfig.MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onResult(new ArrayList<>(result), false, null);
                        }
                    });
                } catch (final PinException e) {
                    deliverStaleGenre(ch, cb, e);
                } catch (final Throwable th) {
                    deliverStaleGenre(ch, cb, new PinException("题材字典加载失败", false, 0));
                }
            }
        });
    }

    private static void deliverStaleGenre(final String ch, final GenreCallback cb, final PinException error) {
        List<PinGenreOption> stale = null;
        GenreEntry mem = getMemGenre(ch);
        if (mem != null && mem.items != null && !mem.items.isEmpty()) {
            stale = mem.items;
        } else {
            stale = loadGenreFromHawk(ch);
        }
        final List<PinGenreOption> fallback = stale;
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (cb == null) return;
                if (fallback != null && !fallback.isEmpty()) {
                    cb.onResult(new ArrayList<>(fallback), true, error);
                } else {
                    cb.onResult(null, false, error);
                }
            }
        });
    }

    private static boolean isFresh(long ts) {
        return ts > 0 && (System.currentTimeMillis() - ts) < GENRE_TTL_MS;
    }

    private static GenreEntry getMemGenre(String ch) {
        synchronized (MEM_GENRES) {
            return MEM_GENRES.get(ch);
        }
    }

    private static void putMemGenre(String ch, List<PinGenreOption> items, long ts) {
        synchronized (MEM_GENRES) {
            MEM_GENRES.put(ch, new GenreEntry(new ArrayList<>(items), ts));
        }
    }

    /** Hawk 读-改-写与字典节点读取共用同一把锁（审查 I2：IO 3 线程并发切换频道不会互相覆盖）。 */
    private static final Object GENRE_LOCK = new Object();

    private static void saveGenre(String ch, List<PinGenreOption> list, long ts) {
        putMemGenre(ch, list, ts);
        PinGenreDictionary.put(ch, list);
        synchronized (GENRE_LOCK) {
            try {
                JSONObject root = loadGenreRoot();
                JSONObject node = new JSONObject();
                node.put("ts", ts);
                JSONArray items = new JSONArray();
                for (PinGenreOption o : list) {
                    if (o == null) continue;
                    JSONObject item = new JSONObject();
                    item.put("id", o.id == null ? "" : o.id);
                    item.put("name", o.name == null ? "" : o.name);
                    item.put("numeric", o.numeric);
                    items.put(item);
                }
                node.put("items", items);
                root.put(ch, node);
                Hawk.put(HawkConfig.PIN_GENRE_CACHE_V1, root.toString());
            } catch (Throwable ignored) {
            }
        }
    }

    private static JSONObject loadGenreRoot() {
        try {
            String raw = Hawk.get(HawkConfig.PIN_GENRE_CACHE_V1, "");
            if (!TextUtils.isEmpty(raw)) return new JSONObject(raw);
        } catch (Throwable ignored) {
        }
        return new JSONObject();
    }

    /** 读取 Hawk 中的字典节点（含时间戳），用于 TTL 判定与回落。 */
    private static GenreEntry loadGenreEntryFromHawk(String ch) {
        synchronized (GENRE_LOCK) {
            try {
                JSONObject root = loadGenreRoot();
                JSONObject node = root.optJSONObject(ch);
                if (node == null) return null;
                long ts = node.optLong("ts", 0L);
                List<PinGenreOption> items = parseGenreItems(node.optJSONArray("items"));
                if (items == null || items.isEmpty()) return null;
                return new GenreEntry(items, ts);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    private static List<PinGenreOption> loadGenreFromHawk(String ch) {
        GenreEntry entry = loadGenreEntryFromHawk(ch);
        return entry == null ? null : entry.items;
    }

    private static List<PinGenreOption> parseGenreItems(JSONArray items) {
        List<PinGenreOption> list = new ArrayList<>();
        if (items == null) return list;
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id", "");
            String name = o.optString("name", "");
            boolean numeric = o.optBoolean("numeric", false);
            if (TextUtils.isEmpty(id) && TextUtils.isEmpty(name)) continue;
            list.add(new PinGenreOption(id, TextUtils.isEmpty(name) ? id : name, numeric));
        }
        return list;
    }

    /** 预热题材字典到 {@link PinGenreDictionary}（供卡片 genre_ids 映射），不发起网络请求。 */
    public static void warmGenreDictionary(String channel) {
        String ch = PinConfig.normalizeChannel(channel);
        if (PinConfig.isMovieChannel(ch)) return;
        List<PinGenreOption> list = null;
        GenreEntry mem = getMemGenre(ch);
        if (mem != null) list = mem.items;
        if (list == null || list.isEmpty()) list = loadGenreFromHawk(ch);
        if (list != null && !list.isEmpty()) PinGenreDictionary.put(ch, list);
    }

    private static PinSearchResult emptySearch() {
        return new PinSearchResult();
    }

    private static void postSearch(final SearchCallback cb, final PinSearchResult result, final PinException error) {
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (cb != null) cb.onResult(result, error);
            }
        });
    }
}
