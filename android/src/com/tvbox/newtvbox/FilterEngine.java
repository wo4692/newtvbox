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
        "配置", "推送", "广告", "请勿信", "直播", "看球", "音乐", "短视", "短剧",
        "小说", "有声", "课堂", "教育", "启蒙", "小学", "初中", "高中", "少儿", "儿童",
        "急救", "教学", "片单", "切源", "预告", "测试", "搜搜", "演唱会", "MV", "本地"
    };

    /** 名称命中：需要绑定网盘/账号或授权后才能使用的源。 */
    private static final String[] ACCOUNT_HINTS = {
        "网盘", "云盘", "云播", "盘搜", "盘她", "盘他", "四盘", "磁力", "种子",
        "授权", "登录", "绑定", "夸克", "百度", "阿里", "天翼", "迅雷", "115",
        "PikPak", "WebDAV", "alist", "我的云盘"
    };

    /** api 命中：网盘分享/种子/需鉴权类 spider。 */
    private static final String[] ACCOUNT_API_HINTS = {
        "pan", "seed", "drive", "xunlei", "quark", "baidu", "tianyi", "guangya",
        "webdav", "alist", "auth", "login", "mydrive"
    };

    /** 通用正向词：仅按名称类别启发，不内置任何具体站点或资源名单。 */
    private static final String[] FEATURED_HINTS = {
        "影视", "电影", "剧集", "点播", "精选", "热门", "高清", "在线"
    };

    /** 空壳应用不预置任何站点白名单；常用精选由用户自行指定。 */
    public static final List<String> FEATURED_KEYS = Collections.emptyList();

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

    public static boolean isAccountRequiredSource(Source source) {
        if (source == null) return false;
        String text = (source.name + " " + source.key).toLowerCase(Locale.ROOT);
        for (String hint : ACCOUNT_HINTS) {
            if (text.contains(hint.toLowerCase(Locale.ROOT))) return true;
        }
        String api = source.api == null ? "" : source.api.toLowerCase(Locale.ROOT);
        for (String hint : ACCOUNT_API_HINTS) {
            if (api.contains(hint)) return true;
        }
        return false;
    }

    /** 源可用性诊断：区分「非点播/无意义」与「需绑定网盘/账号，可能失效」。 */
    public static final class Diagnosis {
        public boolean lowValue;
        public boolean accountRequired;
        public String reason = "可用";
    }

    public static Diagnosis diagnose(Source source) {
        Diagnosis d = new Diagnosis();
        d.accountRequired = isAccountRequiredSource(source);
        // 需绑定账号的源优先归入「需绑定/可能失效」，标记已绑定后不再被低价值规则重复屏蔽
        d.lowValue = !d.accountRequired && isLowValueSource(source);
        if (d.accountRequired) d.reason = "需绑定网盘/账号";
        else if (d.lowValue) d.reason = "非点播/无意义";
        return d;
    }

    public static boolean isFeaturedCandidate(Source source) {
        if (source == null || isLowValueSource(source) || isAccountRequiredSource(source)) return false;
        String text = source.name + " " + source.key;
        for (String hint : FEATURED_HINTS) {
            if (text.contains(hint)) return true;
        }
        return false;
    }

    /** 用户自定义精选关键词：命中源名称或 key 即视为用户指定。 */
    public static boolean matchesCustomKeyword(Source source, Set<String> keywords) {
        if (source == null || keywords == null || keywords.isEmpty()) return false;
        String text = (source.name + " " + source.key).toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            String k = kw == null ? "" : kw.trim().toLowerCase(Locale.ROOT);
            if (k.length() > 0 && text.contains(k)) return true;
        }
        return false;
    }

    public static final class ClassifyOptions {
        public int featuredLimit = 8;
        public boolean autoFilter = true;
        public boolean autoFilterAccount = true;
        public Set<String> manualHidden = new HashSet<String>();
        public Set<String> userPinned = new HashSet<String>();
        public Set<String> customKeywords = new HashSet<String>();
        public Set<String> bound = new HashSet<String>();
    }

    public static final class ClassifyResult {
        public final Set<String> hidden = new HashSet<String>();
        public final Set<String> featured = new HashSet<String>();
        public final Set<String> pendingAccount = new HashSet<String>();
        public final Set<String> pinned = new HashSet<String>();
        public final java.util.Map<String, String> reasons = new java.util.HashMap<String, String>();
    }

    /** 兼容旧调用。 */
    public static ClassifyResult classifySources(List<Source> sources, int limit, boolean autoFilter) {
        ClassifyOptions opts = new ClassifyOptions();
        opts.featuredLimit = limit;
        opts.autoFilter = autoFilter;
        return classifySources(sources, opts);
    }

    /**
     * 自动 + 用户指定混合归类：
     * 1) 用户手动屏蔽最高优先；2) 用户指定精选（白名单/关键词）优先于自动规则；
     * 3) 自动屏蔽非点播源；4) 自动标记「需绑定账号」源；5) 自动推荐精选补足上限。
     */
    public static ClassifyResult classifySources(List<Source> sources, ClassifyOptions opts) {
        ClassifyResult result = new ClassifyResult();
        if (sources == null) return result;
        ClassifyOptions o = opts == null ? new ClassifyOptions() : opts;
        int max = o.featuredLimit > 0 ? o.featuredLimit : 8;
        Set<String> manualHidden = o.manualHidden == null ? new HashSet<String>() : o.manualHidden;
        Set<String> userPinned = o.userPinned == null ? new HashSet<String>() : o.userPinned;
        Set<String> customKeywords = o.customKeywords == null ? new HashSet<String>() : o.customKeywords;
        Set<String> bound = o.bound == null ? new HashSet<String>() : o.bound;

        for (Source s : sources) {
            if (manualHidden.contains(s.key)) {
                result.hidden.add(s.key);
                result.reasons.put(s.key, "手动屏蔽");
                continue;
            }
            boolean pinned = userPinned.contains(s.key) || matchesCustomKeyword(s, customKeywords);
            if (pinned) {
                result.featured.add(s.key);
                result.pinned.add(s.key);
                continue;
            }
            Diagnosis d = diagnose(s);
            if (d.accountRequired && o.autoFilterAccount && !bound.contains(s.key)) {
                result.hidden.add(s.key);
                result.pendingAccount.add(s.key);
                result.reasons.put(s.key, d.reason);
                continue;
            }
            if (d.lowValue && o.autoFilter) {
                result.hidden.add(s.key);
                result.reasons.put(s.key, d.reason);
            }
        }
        // 自动推荐精选：用户指定优先全量保留，自动推荐仅在剩余名额内补齐
        for (Source s : sources) {
            if (result.featured.size() >= max) break;
            if (result.hidden.contains(s.key) || result.featured.contains(s.key)) continue;
            if (FEATURED_KEYS.contains(s.key)) result.featured.add(s.key);
        }
        for (Source s : sources) {
            if (result.featured.size() >= max) break;
            if (result.hidden.contains(s.key) || result.featured.contains(s.key)) continue;
            if (isFeaturedCandidate(s)) result.featured.add(s.key);
        }
        // 通用词未命中时，按用户配置顺序补足可用源，保证自动精选始终有内容
        for (Source s : sources) {
            if (result.featured.size() >= max) break;
            if (result.hidden.contains(s.key) || result.featured.contains(s.key)
                    || result.pendingAccount.contains(s.key)) continue;
            result.featured.add(s.key);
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
