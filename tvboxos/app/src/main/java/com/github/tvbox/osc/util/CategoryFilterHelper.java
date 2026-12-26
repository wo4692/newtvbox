package com.github.tvbox.osc.util;

import android.text.TextUtils;

import com.github.catvod.crawler.Spider;
import com.github.tvbox.osc.bean.AbsJson;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.bean.SourceBean;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.thoughtworks.xstream.XStream;
import com.thoughtworks.xstream.io.xml.DomDriver;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 分类列表定制抓取：
 * - 类型（genre）多选时分别取各类型结果并取交集
 * - 评分筛选 6+/7+/8+/9+：优先用列表自带评分，缺失时补拉详情评分并缓存
 */
public final class CategoryFilterHelper {

    private CategoryFilterHelper() {
    }

    private static final Gson GSON = new Gson();
    private static final Type ABS_JSON_TYPE = new TypeToken<AbsJson>() {
    }.getType();
    private static final ConcurrentHashMap<String, Float> SCORE_CACHE = new ConcurrentHashMap<>();
    private static final Pattern XML_SCORE = Pattern.compile("<(?:score|vote)>\\s*([0-9]+(?:\\.[0-9]+)?)", Pattern.CASE_INSENSITIVE);

    public static AbsXml fetch(Spider spider, SourceBean sourceBean, MovieSort.SortData sortData, int page) {
        if (spider == null || sourceBean == null || sortData == null) return null;
        final String sourceKey = sourceBean.getKey();
        final int timeout = sourceBean.getPlayTimeoutSeconds();
        final int minRating = sortData.minRating;

        String genreKey = null;
        if (sortData.filters != null) {
            for (MovieSort.SortFilter f : sortData.filters) {
                if (f != null && FilterEngine.isGenreFilter(f.key, f.name)) {
                    genreKey = f.key;
                    break;
                }
            }
        }
        final String finalGenreKey = genreKey;
        final ArrayList<String> genres = new ArrayList<>();
        if (genreKey != null && sortData.filterMultiSelect != null) {
            ArrayList<String> multi = sortData.filterMultiSelect.get(genreKey);
            if (multi != null) {
                for (String g : multi) {
                    if (!TextUtils.isEmpty(g) && !genres.contains(g)) genres.add(g);
                }
            }
        }
        if (genres.isEmpty() && genreKey != null && sortData.filterSelect != null) {
            String single = sortData.filterSelect.get(genreKey);
            if (!TextUtils.isEmpty(single)) genres.add(single);
        }
        final HashMap<String, String> baseExtend = new HashMap<>();
        if (sortData.filterSelect != null) {
            for (Map.Entry<String, String> e : sortData.filterSelect.entrySet()) {
                if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                if (finalGenreKey != null && finalGenreKey.equals(e.getKey())) continue;
                baseExtend.put(e.getKey(), e.getValue());
            }
        }

        if (genres.size() <= 1) {
            HashMap<String, String> extend = new HashMap<>(baseExtend);
            if (finalGenreKey != null && genres.size() == 1) extend.put(finalGenreKey, genres.get(0));
            String raw = requestCategory(spider, sortData.id, page, extend, timeout);
            AbsXml data = parse(raw, sourceKey);
            if (data == null) return null;
            applySourceKey(data, sourceKey);
            if (minRating > 0) {
                if (data.movie == null) data.movie = new Movie();
                data.movie.videoList = applyRating(spider, data.movie.videoList, minRating);
            }
            return data;
        }

        // 多选类型：逐个请求（同一 Spider 可能为单线程 JS 引擎，避免并发排队造成超时），按影片取交集。
        AbsXml merged = null;
        List<Movie.Video> mergedList = null;
        int minPageCount = 0;
        for (String g : genres) {
            HashMap<String, String> extend = new HashMap<>(baseExtend);
            extend.put(finalGenreKey, g);
            String raw = requestCategory(spider, sortData.id, page, extend, timeout);
            AbsXml data = parse(raw, sourceKey);
            if (data == null) {
                // 任一已选类型请求失败，不展示不完整的交集结果
                return null;
            }
            if (data.movie == null) data.movie = new Movie();
            List<Movie.Video> list = data.movie.videoList == null ? new ArrayList<Movie.Video>() : data.movie.videoList;
            if (merged == null) {
                merged = data;
                mergedList = new ArrayList<>(list);
                minPageCount = data.movie.pagecount;
            } else {
                mergedList = FilterEngine.intersectVideos(mergedList, list);
                if (data.movie.pagecount > 0) {
                    minPageCount = minPageCount <= 0 ? data.movie.pagecount : Math.min(minPageCount, data.movie.pagecount);
                }
            }
        }
        if (merged == null) return null;
        if (merged.movie == null) merged.movie = new Movie();
        merged.movie.videoList = mergedList == null ? new ArrayList<Movie.Video>() : mergedList;
        if (minPageCount > 0) merged.movie.pagecount = minPageCount;
        merged.sourceKey = sourceKey;
        if (minRating > 0) merged.movie.videoList = applyRating(spider, merged.movie.videoList, minRating);
        applySourceKey(merged, sourceKey);
        return merged;
    }

    private static String requestCategory(final Spider spider, final String tid, final int page,
                                          final HashMap<String, String> extend, int timeoutSeconds) {
        ExecutorService ex = Executors.newSingleThreadExecutor();
        try {
            Future<String> f = ex.submit(new Callable<String>() {
                @Override
                public String call() {
                    return spider.categoryContent(tid, page + "", true, extend);
                }
            });
            return f.get(Math.max(5, timeoutSeconds), TimeUnit.SECONDS);
        } catch (Throwable th) {
            return null;
        } finally {
            ex.shutdownNow();
        }
    }

    private static void applySourceKey(AbsXml data, String sourceKey) {
        if (data == null) return;
        data.sourceKey = sourceKey;
        if (data.movie != null && data.movie.videoList != null) {
            for (Movie.Video v : data.movie.videoList) {
                if (v != null) v.sourceKey = sourceKey;
            }
        }
    }

    public static AbsXml parse(String raw, String sourceKey) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty()) return null;
        try {
            AbsXml data;
            if (t.startsWith("{") || t.startsWith("[")) {
                AbsJson absJson = GSON.fromJson(t, ABS_JSON_TYPE);
                data = absJson == null ? null : absJson.toAbsXml();
            } else {
                XStream xstream = new XStream(new DomDriver());
                xstream.autodetectAnnotations(true);
                xstream.processAnnotations(AbsXml.class);
                xstream.ignoreUnknownElements();
                if (t.contains("<year></year>")) t = t.replace("<year></year>", "<year>0</year>");
                if (t.contains("<state></state>")) t = t.replace("<state></state>", "<state>0</state>");
                data = (AbsXml) xstream.fromXML(t);
            }
            if (data != null) applySourceKey(data, sourceKey);
            return data;
        } catch (Throwable th) {
            return null;
        }
    }

    private static List<Movie.Video> applyRating(final Spider spider, List<Movie.Video> videos, int minRating) {
        if (videos == null) return new ArrayList<>();
        if (minRating <= 0 || videos.isEmpty()) return videos;
        List<Movie.Video> need = new ArrayList<>();
        for (Movie.Video v : videos) {
            if (v == null) continue;
            if (FilterEngine.scoreOf(v, SCORE_CACHE) > 0f) continue;
            String id = v.id == null ? "" : v.id.trim();
            if (id.isEmpty() || "0".equals(id)) continue;
            String cacheKey = FilterEngine.scoreKey(v);
            if (!SCORE_CACHE.containsKey(cacheKey)) need.add(v);
        }
        // 逐个补拉详情评分：避免同一 JS Spider 内排队导致误超时
        for (Movie.Video v : need) {
            final String id = v.id.trim();
            final String cacheKey = FilterEngine.scoreKey(v);
            if (id.isEmpty() || SCORE_CACHE.containsKey(cacheKey)) continue;
            float score = fetchDetailScore(spider, id);
            if (score > 0f) SCORE_CACHE.put(cacheKey, score);
        }
        return FilterEngine.filterByRating(videos, minRating, SCORE_CACHE);
    }

    private static float fetchDetailScore(final Spider spider, final String id) {
        ExecutorService ex = Executors.newSingleThreadExecutor();
        try {
            Future<String> f = ex.submit(new Callable<String>() {
                @Override
                public String call() {
                    return spider.detailContent(Collections.singletonList(id));
                }
            });
            return parseDetailScore(f.get(3, TimeUnit.SECONDS));
        } catch (Throwable th) {
            return 0f;
        } finally {
            ex.shutdownNow();
        }
    }

    public static float parseDetailScore(String raw) {
        if (raw == null) return 0f;
        String t = raw.trim();
        if (t.isEmpty()) return 0f;
        try {
            if (t.startsWith("{")) {
                AbsJson absJson = GSON.fromJson(t, ABS_JSON_TYPE);
                if (absJson != null && absJson.list != null && !absJson.list.isEmpty()) {
                    AbsJson.AbsJsonVod vod = absJson.list.get(0);
                    if (vod != null) {
                        float douban = FilterEngine.parseScore(vod.vod_douban_score);
                        float score = FilterEngine.parseScore(vod.vod_score);
                        return douban > 0f ? douban : score;
                    }
                }
            } else {
                Matcher m = XML_SCORE.matcher(t);
                if (m.find()) return FilterEngine.parseScore(m.group(1));
            }
        } catch (Throwable ignored) {
        }
        return 0f;
    }
}
