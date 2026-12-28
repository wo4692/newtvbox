package com.github.tvbox.osc.util;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * v3.1.18 季号识别与匹配（纯 Java，不依赖 Android，便于单测）。
 *
 * <p>背景：TMDB / 各数据源对「带季」片名的命名千差万别（{@code 现在就出发第四季}、
 * {@code 现在就出发 第4季}、{@code 现在就出发 4}、{@code S04}、{@code Season 4}），
 * 原有 {@code strictTitleMatch} / {@code PinTitleMatch} / {@code SearchHelper} / {@code LocalLibrary}
 * 完全不识别季号，导致「搜索带季的剧名搜不到，或搜到其它季/无季条目」。</p>
 *
 * <p>已确认口径（硬约束）：
 * <ul>
 *   <li>搜索词带季号 → <b>严格只匹配季号一致</b>：无季条目不命中，其它季排除；</li>
 *   <li>尾随数字（{@code 现在就出发4} / {@code 庆余年2}）<b>仅当搜索词带季标记</b>
 *       （第X季 / X季 / S0X / Season X）时才按季号识别 —— 因此 {@link #parseQuery(String)}
 *       不识别尾随数字（搜索词「庆余年2」「流浪地球2」沿用现有逻辑），
 *       而 {@link #parseCandidate(String, boolean)} 在 {@code allowTrailingNumber=true} 时识别；</li>
 *   <li>搜索词无季标记 → 全链路保持现有行为（能搜出各季）。</li>
 * </ul>
 *
 * <p>规则自检表（已用临时纯 Java 自测程序验证，临时文件未入库）：</p>
 * <pre>
 * 查询 现在就出发第四季 ↔ 现在就出发 第4季   → 命中（季 4，基名 现在就出发）
 * 查询 现在就出发第四季 ↔ 现在就出发第4季    → 命中
 * 查询 现在就出发第四季 ↔ 现在就出发4季      → 命中（不带「第」的数字+季）
 * 查询 现在就出发第四季 ↔ 现在就出发 4       → 命中（候选尾随数字，query 带季标记才识别）
 * 查询 现在就出发第四季 ↔ 现在就出发 S04     → 命中
 * 查询 现在就出发第四季 ↔ 现在就出发 Season 4→ 命中
 * 查询 现在就出发第四季 ↔ 现在就出发         → 不命中（无季，排除）
 * 查询 现在就出发第四季 ↔ 现在就出发 第三季  → 不命中（其它季）
 * 查询 庆余年第二季     ↔ 庆余年2            → 命中
 * 查询 庆余年第二季     ↔ 庆余年             → 不命中
 * 查询 庆余年           → 无季标记，走现有 strictTitleMatch（命中各季）
 * 查询 流浪地球2        → 无季标记（尾随数字不作为季号），原逻辑：命中「流浪地球2」
 * 查询 一年一度喜剧大赛第二季 ↔ 一年一度喜剧大赛 第2季 → 命中（前一个「一」不算季）
 * 查询 X季（无数字）    → 无季标记
 * 「第一季度」          → 不算季（尾部 (?!度)）
 * 「第一百季」          → 不算季（中文数字只支持 1..99，已从字符类移除「百」）
 * 「四季」（无「第」）  → 不算季（无「第」只支持阿拉伯数字+季）
 * 「Season 3 第2季」    → 主标记取 start 最小者：Season 3（季 3）
 * 「4季」（无基名）     → 季号 4，但基名为空 → hasSeason=false，走原有逻辑
 * </pre>
 */
public final class SeasonTitle {

    private SeasonTitle() {
    }

    /** 解析结果：raw + 可读基名 + 归一基名 + 季号 + 是否识别出季号。 */
    public static final class Parsed {
        /** 原始输入。 */
        public final String raw;
        /** 可读基名（保留原文空格/大小写，去掉季标记后 trim；无法对齐时为空串）。 */
        public final String baseRaw;
        /**
         * 归一基名：识别出季号时为「去掉季标记后」的 {@link FilterEngine#normalizeTitle} 结果；
         * 未识别出季号时为 <b>整串</b>归一标题（便于 allowUnmarked 阶段直接比较）。
         */
        public final String baseNorm;
        /** 季号（无效为 0）。 */
        public final int season;
        /** 是否识别出季号（要求季号有效且基名非空）。 */
        public final boolean hasSeason;

        Parsed(String raw, String baseRaw, String baseNorm, int season, boolean hasSeason) {
            this.raw = raw == null ? "" : raw;
            this.baseRaw = baseRaw == null ? "" : baseRaw;
            this.baseNorm = baseNorm == null ? "" : baseNorm;
            this.season = season;
            this.hasSeason = hasSeason;
        }
    }

    /** 第X季（中文数字 / 阿拉伯数字 1-3 位），可出现在任意位置；尾部 (?!度) 排除「第一季度」。 */
    private static final Pattern CN_MARKER =
            Pattern.compile("第\\s*([0-9]{1,3}|[零一二三四五六七八九十两]+)\\s*季(?!度)");
    /** Season N（需字母边界）。 */
    private static final Pattern EN_MARKER =
            Pattern.compile("(?<![a-z0-9])season\\s*(\\d{1,2})(?:e\\d{1,3})?(?![0-9a-z])");
    /** S0N（需字母边界，避免误伤英文单词；S01E01 视作 S01）。 */
    private static final Pattern S_MARKER =
            Pattern.compile("(?<![a-z0-9])s\\s*(\\d{1,2})(?:e\\d{1,3})?(?![0-9a-z])");
    /**
     * v3.1.18-FIX：「不带第」的阿拉伯数字 + 季（现在就出发4季）。数字 1-2 位、前面不是数字/字母、
     * 尾部 (?!度)；不支持无「第」的中文数字 + 季（避免把「四季」误判成第 4 季）。
     */
    private static final Pattern DIGIT_SEASON_MARKER =
            Pattern.compile("(?<![0-9a-z])(\\d{1,2})\\s*季(?!度)");

    private static final Pattern EDGE_SEPARATORS =
            Pattern.compile("^[\\s._\\-·~—、,，]+|[\\s._\\-·~—、,，]+$");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    private static int parseIntSafe(String s) {
        if (s == null || s.isEmpty()) return -1;
        try {
            return Integer.parseInt(s);
        } catch (Throwable th) {
            return -1;
        }
    }

    /** 单个中文数字字符 → 数值；非法返回 -1。 */
    private static int singleDigit(String s) {
        if (s == null || s.length() != 1) return -1;
        switch (s.charAt(0)) {
            case '零':
                return 0;
            case '一':
                return 1;
            case '二':
            case '两':
                return 2;
            case '三':
                return 3;
            case '四':
                return 4;
            case '五':
                return 5;
            case '六':
                return 6;
            case '七':
                return 7;
            case '八':
                return 8;
            case '九':
                return 9;
            default:
                return -1;
        }
    }

    /**
     * 中文数字 → 季号（支持 1..99）：零/一..九/两、十、十一、二十、二十三；越界或非法返回 -1。
     * 仅在「第…季」语境下调用，避免把正常片名里的「一」「两」误判为季号。
     */
    private static int chineseToInt(String s) {
        if (s == null || s.isEmpty()) return -1;
        int ten = s.indexOf('十');
        if (ten >= 0) {
            if (s.indexOf('十', ten + 1) >= 0) return -1;
            String left = s.substring(0, ten);
            String right = s.substring(ten + 1);
            int l = left.isEmpty() ? 1 : singleDigit(left);
            int r = right.isEmpty() ? 0 : singleDigit(right);
            if (l < 0 || r < 0) return -1;
            int v = l * 10 + r;
            return (v >= 1 && v <= 99) ? v : -1;
        }
        int v = singleDigit(s);
        return (v >= 1 && v <= 99) ? v : -1;
    }

    /**
     * 在归一化小写文本中定位主季标记，返回 {start, end, season}；无则 null。
     *
     * <p>v3.1.18-FIX：CN / EN / S / 裸数字+季 四种模式各取首个有效匹配，再取 {@code start()} 最小者
     * 作为主标记（不再按模式优先级）——如「Season 3 第2季」取靠前的「Season 3」，
     * 「现在就出发第4季」取起点更靠前的「第4季」（裸数字的「4季」起点更靠后，不会截错基名）。</p>
     */
    private static int[] findExplicitMarker(String low) {
        Pattern[] patterns = {CN_MARKER, EN_MARKER, S_MARKER, DIGIT_SEASON_MARKER};
        int[] best = null;
        for (int i = 0; i < patterns.length; i++) {
            Matcher m = patterns[i].matcher(low);
            while (m.find()) {
                String g = m.group(1);
                // 第 4 季 走阿拉伯数字、第四季 走中文数字，两种写法都要接受
                int v = isAllDigits(g) ? parseIntSafe(g) : chineseToInt(g);
                if (v >= 1 && v <= 99) {
                    if (best == null || m.start() < best[0]) {
                        best = new int[]{m.start(), m.end(), v};
                    }
                    break;
                }
            }
        }
        return best;
    }

    private static boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static String cleanBase(String s) {
        if (s == null) return "";
        String out = EDGE_SEPARATORS.matcher(s).replaceAll("");
        out = MULTI_SPACE.matcher(out).replaceAll(" ").trim();
        return out;
    }

    /**
     * 解析单个文本。
     *
     * @param allowTrailingNumber 是否把「尾随 1-2 位数字」当季号（仅候选且 query 带季标记时允许）
     */
    private static Parsed parse(String rawInput, boolean allowTrailingNumber) {
        String raw = rawInput == null ? "" : rawInput;
        if (raw.trim().isEmpty()) return new Parsed(raw, "", "", 0, false);
        String nfkc;
        try {
            nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        } catch (Throwable th) {
            nfkc = raw;
        }
        String low = nfkc.toLowerCase(Locale.ROOT);
        // 小写化极少数字符会改变长度；此时索引无法映射回原文，可读基名退化为空串
        boolean aligned = low.length() == nfkc.length();

        // 1) 显式季标记：第X季 / Season N / S0N / 裸数字+季
        int[] span = findExplicitMarker(low);
        if (span != null) {
            String baseLow = low.substring(0, span[0]) + " " + low.substring(span[1]);
            String baseNorm = FilterEngine.normalizeTitle(baseLow);
            if (!baseNorm.isEmpty()) {
                String readable = aligned
                        ? cleanBase(nfkc.substring(0, span[0]) + " " + nfkc.substring(span[1]))
                        : "";
                return new Parsed(raw, readable, baseNorm, span[2], true);
            }
            // 基名为空（如仅输入「4季」/「第4季」）：保留季号，但不算「带季文本」
            // （无基名无法做严格匹配，hasSeason=false → 调用方走原有逻辑）
            return new Parsed(raw, "", "", span[2], false);
        }

        // 2) 尾随 1-2 位数字（仅当调用方允许）
        if (allowTrailingNumber) {
            String tl = low.trim();
            String tr = aligned ? nfkc.trim() : "";
            int len = tl.length();
            int i = len;
            while (i > 0 && Character.isDigit(tl.charAt(i - 1))) i--;
            int cnt = len - i;
            // cnt=1..2：数字不是 4 位年份，也不接受 3 位以上长整数
            if (cnt >= 1 && cnt <= 2 && i > 0) {
                int v = parseIntSafe(tl.substring(i));
                String prefixLow = tl.substring(0, i);
                String prefixNorm = FilterEngine.normalizeTitle(prefixLow);
                // 基名至少 2 个字符，且基名末尾不是数字
                if (v >= 1 && v <= 99 && prefixNorm.length() >= 2
                        && !Character.isDigit(prefixNorm.charAt(prefixNorm.length() - 1))) {
                    String readable = aligned ? cleanBase(tr.substring(0, i)) : "";
                    return new Parsed(raw, readable, prefixNorm, v, true);
                }
            }
        }

        // 3) 无季：baseNorm 取整串归一标题
        return new Parsed(raw, cleanBase(nfkc), FilterEngine.normalizeTitle(low), 0, false);
    }

    /** 解析<b>搜索词</b>：只认显式季标记（口径：搜索词里的尾随数字不当季号）。 */
    public static Parsed parseQuery(String query) {
        return parse(query, false);
    }

    /**
     * 解析<b>候选标题</b>。
     *
     * @param allowTrailingNumber 通常传 {@code SeasonTitle.parseQuery(query).hasSeason}
     */
    public static Parsed parseCandidate(String title, boolean allowTrailingNumber) {
        return parse(title, allowTrailingNumber);
    }

    /** 搜索词是否带季标记。 */
    public static boolean queryHasSeason(String query) {
        return parseQuery(query).hasSeason;
    }

    /** 候选标题解析出的季号（无季返回 0）。 */
    public static int seasonOf(String title) {
        return parseCandidate(title, true).season;
    }

    /**
     * 严格季号匹配（供 strictTitleMatch / PinTitleMatch / LocalLibrary 等使用）。
     *
     * <p>约定：query <b>无季</b> 时返回 false，调用方需自行走原有「归一后包含 + 衍生词排除」逻辑；
     * query 有季时要求候选解析出季号、季号相等、基名相等，并排除衍生词
     * （解说/预告/花絮/混剪/速看/盘点/精彩片段/番外，query 自带该词时除外）。</p>
     */
    public static boolean matches(String query, String candidateTitle) {
        Parsed q = parseQuery(query);
        if (!q.hasSeason) return false;
        Parsed c = parseCandidate(candidateTitle, true);
        if (!c.hasSeason || c.season != q.season) return false;
        if (!c.baseNorm.equals(q.baseNorm)) return false;
        return !excludedByDerivative(query, candidateTitle);
    }

    /**
     * TMDB 结果匹配（同上，但允许「基名回退」阶段放行无季条目）。
     *
     * <ul>
     *   <li>query 无季：返回 true（不参与过滤）；</li>
     *   <li>{@code allowUnmarked=false}：季号必须相等 + 基名相等（无季候选不命中）；</li>
     *   <li>{@code allowUnmarked=true}：基名相等即可（无季候选放行，其它季仍排除）；</li>
     * </ul>
     */
    public static boolean matchesTmdb(String query, String title, boolean allowUnmarked) {
        Parsed q = parseQuery(query);
        if (!q.hasSeason) return true;
        Parsed c = parseCandidate(title, true);
        if (!c.baseNorm.equals(q.baseNorm)) return false;
        if (c.hasSeason) {
            if (c.season != q.season) return false;
        } else if (!allowUnmarked) {
            return false;
        }
        return !excludedByDerivative(query, title);
    }

    /** 衍生词排除：候选含衍生词而 query 不含则排除。 */
    private static boolean excludedByDerivative(String query, String candidateTitle) {
        String t = FilterEngine.normalizeTitle(candidateTitle);
        String qn = FilterEngine.normalizeTitle(query);
        return FilterEngine.hasDerivativeWord(t) && !FilterEngine.hasDerivativeWord(qn);
    }

    /**
     * 搜索词变体：query 无季 → 仅 {@code [query]}；有季 → 去重后的 {@code [原词, 基名]}（最多 2 个）。
     *
     * <p>基名取原文去季标记后的<b>可读形式</b>（保留原文空格/大小写，不接受归一后的无空格串）。
     * 不生成「下一季」（旧 SearchHelper 的 nextSeason 行为已废弃）。</p>
     */
    public static List<String> variants(String query, int max) {
        List<String> out = new ArrayList<>();
        String original = query == null ? "" : query.trim();
        if (original.isEmpty()) return out;
        out.add(original);
        Parsed p = parseQuery(query);
        if (!p.hasSeason) return out;
        String base = p.baseRaw != null && !p.baseRaw.isEmpty() ? p.baseRaw : p.baseNorm;
        if (base != null && !base.trim().isEmpty() && !out.contains(base)) {
            if (!FilterEngine.normalizeTitle(base).equals(FilterEngine.normalizeTitle(original))) {
                out.add(base);
            }
        }
        int limit = Math.max(1, max);
        while (out.size() > limit) out.remove(out.size() - 1);
        return out;
    }
}
