package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 客户端筛选核心规则：
 * 1) 片名关键词搜索（片名包含关键词，过滤解说/预告等衍生内容）
 * 2) 类型（genre）多选取交集
 * 3) 评分下限 6+ / 7+ / 8+ / 9+
 * 4) 数据源「云盘/账号类源」标签诊断与低价值源识别
 */
public final class FilterEngine {

    private FilterEngine() {
    }

    public static final int[] RATING_OPTIONS = {0, 6, 7, 8, 9};

    private static final String[] RATING_LABELS = {"不限", "6+", "7+", "8+", "9+"};

    private static final Pattern PUNCT = Pattern.compile("[·•・:：\\-—_~～!！?？,，.。'\"“”‘’()（）\\[\\]【】|｜/\\\\]");
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final String SUFFIX =
            "(更新至第?\\d+集|第?\\d+集全|全\\d+集|\\d+集全|完结|\\d{4}年?|4k|1080p|720p|蓝光|超清|高清|国语|粤语|中字|hd|tc)$";
    private static final Pattern SCORE_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    /** 云盘/账号类源启发式识别（仅作标签与诊断，不影响播放）。 */
    private static final String[] ACCOUNT_HINTS = {
            "网盘", "云盘", "云播", "盘搜", "盘她", "盘他", "四盘", "磁力", "种子",
            "授权", "登录", "绑定", "账号", "夸克", "百度", "阿里", "天翼", "迅雷", "115",
            "pikpak", "webdav", "alist", "mydrive", "cloud-drive", "clouddrive", "我的云盘"
    };

    /** 非点播/无意义/工具类源名称关键词。 */
    private static final String[] LOW_VALUE_HINTS = {
            "配置", "推送", "广告", "请勿信", "直播", "看球", "音乐", "短视", "短剧",
            "小说", "有声", "课堂", "教育", "启蒙", "小学", "初中", "高中", "少儿", "儿童",
            "急救", "教学", "片单", "切源", "预告", "测试", "搜搜", "演唱会", "mv", "本地",
            "一直播", "回放", "盘"
    };

    /** 自动精选候选的正向词（仅作启发式，不内置任何具体站点）。 */
    private static final String[] FEATURED_HINTS = {
            "影视", "电影", "剧集", "点播", "精选", "热门", "高清", "在线", "4k", "不卡", "秒播", "多线"
    };

    private static final String[] GENRE_NAMES = {"类型", "题材", "分类", "类别", "genre"};
    private static final String[] GENRE_KEYS = {"class", "type", "genre", "category", "cate", "tid"};

    public static String ratingLabel(int minRating) {
        for (int i = 0; i < RATING_OPTIONS.length; i++) {
            if (RATING_OPTIONS[i] == minRating) return RATING_LABELS[i];
        }
        return "不限";
    }

    /** 片名归一化：全半角统一、去标点、去空白、大小写忽略与常见集数/画质后缀。 */
    public static String normalizeTitle(String input) {
        if (input == null) return "";
        String s = Normalizer.normalize(input, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        s = PUNCT.matcher(s).replaceAll("");
        s = SPACE.matcher(s).replaceAll("");
        return s.replaceAll(SUFFIX, "");
    }

    /** 解说/预告等非正片衍生词：搜索正片时不混入。 */
    private static final String[] DERIVATIVE_WORDS = {"解说", "预告", "花絮", "混剪", "速看", "盘点", "精彩片段", "番外"};

    private static boolean hasDerivativeWord(String s) {
        if (s == null) return false;
        for (String w : DERIVATIVE_WORDS) {
            if (s.contains(w)) return true;
        }
        return false;
    }

    /**
     * 关键词匹配：片名包含关键词即命中（如「哈利」命中「哈利·波特与魔法石」、
     * 「庆余年」命中「庆余年第二季」）；仅排除「解说/预告/花絮/番外」等衍生内容，
     * 除非关键词本身就包含这些词。
     */
    public static boolean strictTitleMatch(String query, String title) {
        String q = normalizeTitle(query);
        String t = normalizeTitle(title);
        if (q.length() == 0 || t.length() == 0) return false;
        if (!t.contains(q)) return false;
        if (!q.equals(t) && hasDerivativeWord(t) && !hasDerivativeWord(q)) return false;
        return true;
    }

    /** 模糊匹配（关闭严格模式时的对照实现）：只要片名包含关键词即命中，不过滤衍生内容。 */
    public static boolean looseTitleMatch(String query, String title) {
        String q = normalizeTitle(query);
        String t = normalizeTitle(title);
        return q.length() > 0 && t.length() > 0 && t.contains(q);
    }

    /** 评分文本解析，返回 0 表示无有效评分。 */
    public static float parseScore(String text) {
        if (text == null || text.trim().isEmpty()) return 0f;
        Matcher m = SCORE_PATTERN.matcher(text);
        while (m.find()) {
            try {
                float v = Float.parseFloat(m.group(1));
                if (v > 0f && v <= 10f) return v;
            } catch (Throwable ignored) {
            }
        }
        return 0f;
    }

    /**
     * 评分下限（累计筛选）：
     * 6+ 表示所有评分 > 6 的影片（含 6.1~10），不是 6~7 区间；
     * 7+ / 8+ / 9+ 同理，均为「大于该分值」。
     */
    public static boolean matchRating(float score, int minRating) {
        if (minRating <= 0) return true;
        return score > 0f && score > minRating;
    }

    public static boolean isGenreFilter(String key, String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String hint : GENRE_NAMES) {
            if (n.contains(hint)) return true;
        }
        String k = key == null ? "" : key.toLowerCase(Locale.ROOT);
        for (String hint : GENRE_KEYS) {
            if (k.equals(hint)) return true;
        }
        return false;
    }

    public static boolean isAccountRequired(SourceBean bean) {
        if (bean == null) return false;
        String text = (bean.getName() + " " + bean.getKey() + " " + bean.getExt() + " " + bean.getJar())
                .toLowerCase(Locale.ROOT);
        for (String hint : ACCOUNT_HINTS) {
            if (text.contains(hint)) return true;
        }
        return false;
    }

    public static boolean isLowValueSource(SourceBean bean) {
        if (bean == null) return true;
        if (isAccountRequired(bean)) return false;
        String text = (bean.getName() + " " + bean.getKey()).toLowerCase(Locale.ROOT);
        for (String hint : LOW_VALUE_HINTS) {
            if (text.contains(hint)) return true;
        }
        return false;
    }

    public static boolean isAutoFeaturedCandidate(SourceBean bean) {
        if (bean == null || bean.getKey().isEmpty() || bean.getName().isEmpty()) return false;
        if (isLowValueSource(bean) || isAccountRequired(bean)) return false;
        if (!bean.isSearchable()) return false;
        String text = (bean.getName() + " " + bean.getKey()).toLowerCase(Locale.ROOT);
        for (String hint : FEATURED_HINTS) {
            if (text.contains(hint)) return true;
        }
        return true;
    }

    /** 视频交集：按站点内 id 匹配（id 缺失时用归一化片名）。保持 base 顺序。 */
    public static List<Movie.Video> intersectVideos(List<Movie.Video> base, List<Movie.Video> other) {
        if (base == null) return new ArrayList<>();
        if (other == null || other.isEmpty()) return new ArrayList<>();
        Set<String> otherKeys = new HashSet<>();
        for (Movie.Video v : other) {
            if (v != null) otherKeys.add(videoKey(v));
        }
        List<Movie.Video> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Movie.Video v : base) {
            if (v == null) continue;
            String key = videoKey(v);
            if (key.isEmpty()) continue;
            if (otherKeys.contains(key) && seen.add(key)) {
                result.add(v);
            }
        }
        return result;
    }

    public static String videoKey(Movie.Video v) {
        if (v == null) return "";
        String id = v.id == null ? "" : v.id.trim();
        if (!id.isEmpty() && !"0".equals(id)) return "id:" + id;
        String name = normalizeTitle(v.name);
        return name.isEmpty() ? "" : "name:" + name;
    }

    public static List<Movie.Video> filterByRating(List<Movie.Video> videos, int minRating, java.util.Map<String, Float> knownScores) {
        if (videos == null) return new ArrayList<>();
        if (minRating <= 0) return new ArrayList<>(videos);
        List<Movie.Video> result = new ArrayList<>();
        for (Movie.Video v : videos) {
            if (v == null) continue;
            float score = scoreOf(v, knownScores);
            if (matchRating(score, minRating)) result.add(v);
        }
        return result;
    }

    public static String scoreKey(Movie.Video v) {
        if (v == null) return "";
        String sk = v.sourceKey == null ? "" : v.sourceKey;
        String id = v.id == null ? "" : v.id.trim();
        if (!id.isEmpty() && !"0".equals(id)) return sk + "|id|" + id;
        return sk + "|name|" + normalizeTitle(v.name);
    }

    public static float scoreOf(Movie.Video v, java.util.Map<String, Float> knownScores) {
        if (v == null) return 0f;
        float direct = parseScore(v.score);
        if (direct > 0f) return direct;
        String key = scoreKey(v);
        if (knownScores != null && !key.isEmpty()) {
            Float cached = knownScores.get(key);
            if (cached != null && cached > 0f) return cached;
        }
        return 0f;
    }
}
