package com.github.tvbox.osc.pin.local;

import com.github.tvbox.osc.bean.MovieSort;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;

/**
 * TMDB discover 分类接管判定 + 默认筛选行兜底（纯函数）。
 *
 * <p><b>判定不依赖分类名里的「筛选」字样，也不依赖 filters 行名/是否为空</b>：
 * 黑名单优先（榜单/排行/我的豆瓣/热播/热门动漫/正在热映等非筛选分类绝不误接管），
 * 其次按分类名媒体词或 id（{@code movie} / {@code movie_*} / {@code tv} / {@code tv_*}）识别
 * 电影筛选 / 电视剧筛选。{@code flag} 仅作弱提示，不单独触发接管（宁可不接管，不误接管）。</p>
 *
 * <p>自定义配置缺少 地区 / 排序 / 年代 / 电视剧类型行时，由 {@link #ensureDefaultRows} 幂等补齐并迁移旧
 * {@code filterSelect} key，保证筛选面板与 {@code DiscoverFilterBuilder} 的参数构建始终可用。</p>
 */
public final class LocalCategory {

    private LocalCategory() {
    }

    public static final int NONE = 0;
    public static final int MOVIE = 1;
    public static final int TV = 2;

    /** 非筛选分类名关键词（黑名单优先，命中即 NONE）。 */
    private static final String[] EXCLUDED_NAME_WORDS = {
            "榜", "排行", "热播", "热门", "热映", "院线", "口碑", "热搜",
            "我的", "豆瓣", "精选", "推荐", "最新", "经典", "高分", "动漫", "动画",
            "综艺", "片单", "收藏", "追剧", "直播", "频道", "记录"
    };

    /** 明确排除的分类 id 词元序列（连续词元匹配，不做子串匹配，避免误伤含子串的自定义 id）。 */
    private static final String[][] EXCLUDED_ID_SEQUENCES = {
            {"interests"},
            {"hot", "gaia"},
            {"tv", "hot"},
            {"show", "hot"},
            {"tv", "animation"},
            {"rank", "list", "movie"},
            {"rank", "list", "tv"}
    };

    /** 通用非筛选 id 词元（整词元精确匹配；仅 top\d+ 允许数字后缀，避免 topic_movie/hotel_movie 误伤）。 */
    private static final String[] EXCLUDED_ID_TOKENS = {
            "rank", "top", "hot", "my", "favorite", "collection"
    };

    private static final String[] TV_NAME_WORDS = {"电视剧", "电视", "剧集", "连续剧"};
    private static final String[] MOVIE_NAME_WORDS = {"电影", "影片", "影视"};

    /** 黑名单判定（优先级最高；name 与 id 任一命中即视为非筛选分类）。 */
    public static boolean isExcluded(String name, String id) {
        String n = clean(name);
        for (int i = 0; i < EXCLUDED_NAME_WORDS.length; i++) {
            if (n.contains(EXCLUDED_NAME_WORDS[i])) return true;
        }
        String sid = clean(id);
        if (sid.isEmpty()) return false;
        String[] tokens = sid.split("[^a-z0-9]+");
        // 精确词元序列（DoubanSource 的 7 个非筛选分类）
        for (int s = 0; s < EXCLUDED_ID_SEQUENCES.length; s++) {
            if (containsSequence(tokens, EXCLUDED_ID_SEQUENCES[s])) return true;
        }
        // 通用整词元黑名单
        for (int t = 0; t < tokens.length; t++) {
            String token = tokens[t];
            if (token.isEmpty()) continue;
            for (int i = 0; i < EXCLUDED_ID_TOKENS.length; i++) {
                String w = EXCLUDED_ID_TOKENS[i];
                if (token.equals(w)) return true;
                if ("top".equals(w) && token.startsWith("top") && isDigits(token.substring(3))) return true;
            }
        }
        return false;
    }

    private static boolean containsSequence(String[] tokens, String[] seq) {
        for (int i = 0; i <= tokens.length - seq.length; i++) {
            boolean match = true;
            for (int j = 0; j < seq.length; j++) {
                if (!seq[j].equals(tokens[i + j])) {
                    match = false;
                    break;
                }
            }
            if (match) return true;
        }
        return false;
    }

    private static boolean isDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    /** 判定该分类是否由 TMDB discover 接管：NONE / MOVIE / TV。 */
    public static int detect(MovieSort.SortData s) {
        if (s == null) return NONE;
        String n = clean(s.name);
        String id = clean(s.id);
        // ① 黑名单优先
        if (isExcluded(n, id)) return NONE;
        // ② 电视剧
        if (containsAny(n, TV_NAME_WORDS) || isMediaId(id, "tv")) return TV;
        // ③ 电影
        if (containsAny(n, MOVIE_NAME_WORDS) || isMediaId(id, "movie")) return MOVIE;
        // ④ flag 仅弱提示，不命中媒体词/id 即 NONE（宁可不接管，不误接管）
        return NONE;
    }

    private static boolean isMediaId(String id, String prefix) {
        return id.equals(prefix) || id.startsWith(prefix + "_");
    }

    private static boolean containsAny(String s, String[] words) {
        for (int i = 0; i < words.length; i++) {
            if (s.contains(words[i])) return true;
        }
        return false;
    }

    // ---------------- 默认筛选行兜底（幂等） ----------------

    /**
     * 仅当 {@link #findArea} / {@link #findSort} / {@link #findYear}（及 TV 的 {@link #findType}）
     * 返回 null 时补内置默认行，已有行完全保持原样；默认行 key 为 type/area/sort/year，
     * 并写入 {@code sortData.filters}、迁移旧 {@code filterSelect} key，
     * 供 {@code LocalFilterPanel} / {@code DiscoverFilterBuilder} 复用。
     * 接管瞬间和打开筛选面板时均可安全重复调用。
     */
    public static void ensureDefaultRows(MovieSort.SortData s, int cat) {
        if (s == null || (cat != MOVIE && cat != TV)) return;
        if (s.filters == null) s.filters = new ArrayList<MovieSort.SortFilter>();
        if (cat == TV && findType(s) == null) {
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("不限", "");
            values.put("电视剧", "电视剧");
            values.put("综艺", "综艺");
            s.filters.add(defaultRow("type", "类型", values));
            migrateSelection(s, "type", "类型");
        }
        if (!hasStrict(s, "地区", "area", "region")) {
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("全部", "");
            values.put("华语", "华语");
            values.put("欧美", "欧美");
            values.put("韩国", "韩国");
            values.put("日本", "日本");
            values.put("美国", "美国");
            values.put("英国", "英国");
            values.put("法国", "法国");
            values.put("德国", "德国");
            values.put("印度", "印度");
            values.put("泰国", "泰国");
            values.put("国外", "国外");
            values.put("其它", "其它");
            s.filters.add(defaultRow("area", "地区", values));
            migrateSelection(s, "area", "地区", "区域");
        }
        if (!hasStrict(s, "排序", "sort")) {
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("近期热度", "T");
            values.put(cat == TV ? "首播时间" : "首映时间", "R");
            values.put("高分优先", "S");
            s.filters.add(defaultRow("sort", "排序", values));
            migrateSelection(s, "sort", "排序");
        }
        if (!hasStrict(s, "年代", "year")) {
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("全部", "");
            values.put("2020年代", "2020年代");
            values.put("2010年代", "2010年代");
            values.put("2000年代", "2000年代");
            values.put("90年代", "90年代");
            values.put("80年代", "80年代");
            values.put("70年代", "70年代");
            values.put("更早", "更早");
            s.filters.add(defaultRow("year", "年代", values));
            migrateSelection(s, "year", "年代");
        }
    }

    /** 旧 filterSelect key（如「地区」）迁移到新默认行 key（如 area），新 key 已有值时不动。 */
    private static void migrateSelection(MovieSort.SortData s, String newKey, String... legacyKeys) {
        if (s == null || s.filterSelect == null) return;
        String cur = s.filterSelect.get(newKey);
        if (cur != null && !cur.isEmpty()) return;
        for (int i = 0; i < legacyKeys.length; i++) {
            String oldKey = legacyKeys[i];
            if (!s.filterSelect.containsKey(oldKey)) continue;
            String val = s.filterSelect.remove(oldKey);
            if (val != null && !val.isEmpty()) {
                s.filterSelect.put(newKey, val);
                return;
            }
        }
    }

    private static MovieSort.SortFilter defaultRow(String key, String name,
                                                   LinkedHashMap<String, String> values) {
        MovieSort.SortFilter row = new MovieSort.SortFilter();
        row.key = key;
        row.name = name;
        row.values = values;
        return row;
    }

    // ---------------- 行定位 ----------------

    public static MovieSort.SortFilter findArea(MovieSort.SortData s) {
        return find(s, "地区", "area", "region");
    }

    public static MovieSort.SortFilter findSort(MovieSort.SortData s) {
        return find(s, "排序", "sort");
    }

    public static MovieSort.SortFilter findYear(MovieSort.SortData s) {
        return find(s, "年代", "year");
    }

    /**
     * 电视「类型」行（电视剧 / 综艺 / 不限）。
     * v3.1.1 审查 I3：宽松匹配——文案含「类型」或 key 含 {@code type}（如 tvtype / type_id），
     * 避免行名叫「类型（电视剧/综艺）」或 key 不同时 TV 面板丢掉必需的频道切换行；
     * 同时不会误命中「题材」行（「题材」不含「类型」，key 也不含 type）。
     * 先精确匹配 key/name，再宽松兜底，防止异义自定义行阻断默认行补齐。
     */
    public static MovieSort.SortFilter findType(MovieSort.SortData s) {
        if (s == null || s.filters == null) return null;
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            String fn = clean(f.name);
            String fk = clean(f.key);
            if ("type".equals(fk) || "类型".equals(fn)) return f;
        }
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            String fn = clean(f.name);
            String fk = clean(f.key);
            if (fn.contains("类型") || fk.contains("type")) return f;
        }
        return null;
    }

    public static MovieSort.SortFilter findPlatform(MovieSort.SortData s) {
        return find(s, "平台", "platform");
    }

    /** 是否存在规范行（精确 key 或精确名称），用于默认行补齐判定，避免异义自定义行阻断兜底。 */
    private static boolean hasStrict(MovieSort.SortData s, String nameHint, String... keys) {
        if (s == null || s.filters == null) return false;
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            String fn = clean(f.name);
            String fk = clean(f.key);
            if (nameHint.equals(fn) || nameHint.equals(fk)) return true;
            for (int i = 0; i < keys.length; i++) {
                if (keys[i].equals(fk)) return true;
            }
        }
        return false;
    }

    /** 精确 key → 精确名称 → 宽松包含（兼容 v3.1.1 既有自定义行，不被异义行阻断）。 */
    private static MovieSort.SortFilter find(MovieSort.SortData s, String nameHint, String... keys) {
        if (s == null || s.filters == null) return null;
        // 1) 精确 key 优先
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            String fk = clean(f.key);
            for (int i = 0; i < keys.length; i++) {
                if (keys[i].equals(fk)) return f;
            }
        }
        // 2) 文案 / key 精确等于提示名
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            if (nameHint.equals(clean(f.name)) || nameHint.equals(clean(f.key))) return f;
        }
        // 3) 宽松包含兜底
        for (MovieSort.SortFilter f : s.filters) {
            if (f == null) continue;
            String fn = clean(f.name);
            String fk = clean(f.key);
            if (fn.contains(nameHint) || fk.contains(nameHint)) return f;
            for (int i = 0; i < keys.length; i++) {
                if (!keys[i].equals(nameHint) && fk.contains(keys[i])) return f;
            }
        }
        return null;
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("\u3000", " ").trim().toLowerCase(Locale.ROOT);
    }
}
