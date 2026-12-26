package com.tvbox.newtvbox;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 与 web/filter-engine.js 逻辑完全一致的纯 Java 筛选引擎：
 * 1) 片名严格模式（完全一致或严格子集）
 * 2) 类型多选取交集 + 评分下限 6+/7+/8+/9+
 * 3) 数据源三态归类（精选 / 显示 / 自动屏蔽）
 */
public final class FilterEngine {
    private FilterEngine() {}

    public static final int[] RATING_OPTIONS = {0, 6, 7, 8, 9};

    private static final String[] LOW_VALUE_HINTS = {
        "配置", "云盘", "推送", "广告", "请勿信", "直播", "看球", "音乐", "短视", "短剧",
        "小说", "有声", "课堂", "教育", "启蒙", "小学", "初中", "高中", "少儿", "儿童",
        "急救", "教学", "片单", "切源", "预告", "测试", "搜搜", "盘搜", "四盘", "盘她",
        "盘他", "磁力", "演唱会", "MV"
    };

    private static final String[] FEATURED_HINTS = {
        "多多", "农民", "八零", "金牌", "师兄", "独播", "爱看", "半日", "看剧", "咕噜",
        "光影", "厂长", "立播", "瓜子", "花生", "糯米", "文采", "奶酪", "荐片", "热播",
        "风云", "皮蛋", "剧迷", "聚剧", "粤迷", "韩迷", "玩偶", "不卡", "秒播", "多线"
    };

    public static final List<String> FEATURED_KEYS = Collections.unmodifiableList(Arrays.asList(
        "咕噜", "多多", "师兄", "半日99", "看剧", "独播影视", "金牌影视", "爱看机器人",
        "光影", "厂长", "立播", "瓜子", "糯米", "奶酪", "荐片", "玩偶", "剧迷", "花生"
    ));

    private static final String PUNCT = "[·•・:：\\-—_~～!！?？,，.。'\"“”‘’()（）\\[\\]【】|｜/\\\\]";
    private static final String SUFFIX =
        "(更新至第?\\d+集|第?\\d+集全|全\\d+集|\\d+集全|完结|\\d{4}年?|4k|1080p|720p|蓝光|超清|高清|国语|粤语|中字|hd|tc)$";

    /** 片名归一化：去标点、空白、大小写与常见集数/画质后缀。 */
    public static String normalizeTitle(String input) {
        if (input == null) return "";
        String s = Normalizer.normalize(input, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        s = s.replaceAll(PUNCT, "").replaceAll("\\s+", "");
        return s.replaceAll(SUFFIX, "");
    }

    /** 严格匹配：归一化后完全一致，或片名是关键词的严格子集。 */
    public static boolean strictTitleMatch(String query, String title) {
        String q = normalizeTitle(query);
        String t = normalizeTitle(title);
        if (q.length() == 0 || t.length() == 0) return false;
        return q.equals(t) || (t.length() < q.length() && q.contains(t));
    }

    /** 模糊匹配（对照用）：关键词是片名的子串即命中。 */
    public static boolean looseTitleMatch(String query, String title) {
        String q = normalizeTitle(query);
        String t = normalizeTitle(title);
        return q.length() > 0 && t.length() > 0 && t.contains(q);
    }

    public static boolean matchTitle(String query, String title, boolean strict) {
        if (query == null || query.trim().length() == 0) return true;
        return strict ? strictTitleMatch(query, title) : looseTitleMatch(query, title);
    }

    /** 类型多选取交集：所选的每个 genre 都必须出现在影片类型中。 */
    public static boolean matchGenres(List<String> itemGenres, List<String> selectedGenres) {
        if (selectedGenres == null || selectedGenres.isEmpty()) return true;
        Set<String> set = new HashSet<String>();
        if (itemGenres != null) set.addAll(itemGenres);
        for (String g : selectedGenres) {
            if (!set.contains(g)) return false;
        }
        return true;
    }

    /** 评分下限：无评分或 0 分在设定下限后不显示。 */
    public static boolean matchRating(double rating, double minRating) {
        if (minRating <= 0) return true;
        return rating >= minRating;
    }

    public static boolean isSourceVisible(String sourceKey, Set<String> hidden) {
        return hidden == null || !hidden.contains(sourceKey);
    }

    public static boolean isLowValueSource(Source source) {
        if (source == null) return false;
        String text = (source.name + " " + source.key).toLowerCase(Locale.ROOT);
        for (String hint : LOW_VALUE_HINTS) {
            if (text.contains(hint.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    public static boolean isFeaturedCandidate(Source source) {
        if (isLowValueSource(source)) return false;
        String text = source.name + " " + source.key;
        for (String hint : FEATURED_HINTS) {
            if (text.contains(hint)) return true;
        }
        return false;
    }

    public static final class ClassifyResult {
        public final Set<String> hidden = new HashSet<String>();
        public final Set<String> featured = new HashSet<String>();
    }

    /** 为新配置计算默认归类：仅展示少量常用精选源，其余折叠或屏蔽。 */
    public static ClassifyResult classifySources(List<Source> sources, int limit, boolean autoFilter) {
        ClassifyResult result = new ClassifyResult();
        if (sources == null) return result;
        int max = limit > 0 ? limit : 8;
        if (autoFilter) {
            for (Source s : sources) {
                if (isLowValueSource(s)) result.hidden.add(s.key);
            }
        }
        for (Source s : sources) {
            if (result.featured.size() >= max) break;
            if (!result.hidden.contains(s.key) && FEATURED_KEYS.contains(s.key)) {
                result.featured.add(s.key);
            }
        }
        for (Source s : sources) {
            if (result.featured.size() >= max) break;
            if (!result.hidden.contains(s.key) && isFeaturedCandidate(s)) {
                result.featured.add(s.key);
            }
        }
        return result;
    }

    public static final class FilterOptions {
        public String query = "";
        public boolean strict = true;
        public List<String> genres = new ArrayList<String>();
        public double minRating = 0;
        public String mediaType = "";
        public Set<String> hiddenSources = new HashSet<String>();
    }

    public static List<MediaItem> filterItems(List<MediaItem> items, FilterOptions opts) {
        List<MediaItem> kept = new ArrayList<MediaItem>();
        if (items == null) return kept;
        for (MediaItem item : items) {
            if (!isSourceVisible(item.sourceKey, opts.hiddenSources)) continue;
            if (opts.mediaType != null && opts.mediaType.length() > 0
                    && !opts.mediaType.equals(item.mediaType)) continue;
            if (!matchGenres(item.genres, opts.genres)) continue;
            if (!matchRating(item.rating, opts.minRating)) continue;
            if (!matchTitle(opts.query, item.title, opts.strict)) continue;
            kept.add(item);
        }
        return kept;
    }
}
