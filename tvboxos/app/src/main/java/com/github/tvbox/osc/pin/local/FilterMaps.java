package com.github.tvbox.osc.pin.local;

import android.text.TextUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * 筛选选项（地区 / 年代 / 排序 / 评分）↔ 本地库查询条件的映射，位序与 {@code gen_pinlib.py} 的
 * {@code COUNTRY_ORDER} 严格一致。
 */
public final class FilterMaps {

    private FilterMaps() {
    }

    // ---------------- 国家 / 地区（32 位） ----------------

    /** 位序：0 中国 CN、1 中国香港 HK、2 中国台湾 TW、3 美国 US、4 韩国 KR、5 日本 JP、6 英国 GB、
     * 7 法国 FR、8 德国 DE、9 意大利 IT、10 西班牙 ES、11 印度 IN、12 泰国 TH、13 俄罗斯 RU、
     * 14 加拿大 CA、15 澳大利亚 AU、16 爱尔兰 IE、17 瑞典 SE、18 巴西 BR、19 丹麦 DK、
     * 20 菲律宾 PH、21 新加坡 SG、22 马来西亚 MY、23 荷兰 NL、24 比利时 BE、25 奥地利 AT、
     * 26 瑞士 CH、27 葡萄牙 PT、28 新西兰 NZ、29 波兰 PL、30 墨西哥 MX、31 其它。 */
    public static final String[] COUNTRY_CODES = {
            "CN", "HK", "TW", "US", "KR", "JP", "GB", "FR", "DE", "IT",
            "ES", "IN", "TH", "RU", "CA", "AU", "IE", "SE", "BR", "DK",
            "PH", "SG", "MY", "NL", "BE", "AT", "CH", "PT", "NZ", "PL",
            "MX", "OTHER"
    };

    private static final HashMap<String, Integer> CODE_BIT = new HashMap<>();

    /** 华语 = CN | HK | TW。 */
    public static final int MASK_CNY = (1 << 0) | (1 << 1) | (1 << 2);

    /** 国外 = (country_mask & MASK_CNY) == 0 && country_mask != 0（由查询层特判）。 */
    public static final int MASK_OUAMEI;

    static {
        int ouamei = 0;
        String[] ouameiCodes = {"US", "GB", "FR", "DE", "IT", "ES", "CA", "AU", "IE", "SE",
                "DK", "NL", "BE", "AT", "CH", "PT", "NZ", "PL", "MX"};
        for (int i = 0; i < COUNTRY_CODES.length; i++) CODE_BIT.put(COUNTRY_CODES[i], i);
        for (String c : ouameiCodes) {
            Integer bit = CODE_BIT.get(c);
            if (bit != null) ouamei |= (1 << bit);
        }
        MASK_OUAMEI = ouamei;
    }

    /** 中文地区名 → 国家代码（与 generation 脚本 country 位图契约一致）。 */
    private static final HashMap<String, String> NAME_CODE = new HashMap<>();

    static {
        NAME_CODE.put("中国大陆", "CN");
        NAME_CODE.put("中国", "CN");
        NAME_CODE.put("大陆", "CN");
        NAME_CODE.put("内地", "CN");
        NAME_CODE.put("中国香港", "HK");
        NAME_CODE.put("香港", "HK");
        NAME_CODE.put("港剧", "HK");
        NAME_CODE.put("中国台湾", "TW");
        NAME_CODE.put("台湾", "TW");
        NAME_CODE.put("台剧", "TW");
        NAME_CODE.put("美国", "US");
        NAME_CODE.put("美剧", "US");
        NAME_CODE.put("韩国", "KR");
        NAME_CODE.put("韩剧", "KR");
        NAME_CODE.put("日本", "JP");
        NAME_CODE.put("日剧", "JP");
        NAME_CODE.put("英国", "GB");
        NAME_CODE.put("法国", "FR");
        NAME_CODE.put("德国", "DE");
        NAME_CODE.put("意大利", "IT");
        NAME_CODE.put("西班牙", "ES");
        NAME_CODE.put("印度", "IN");
        NAME_CODE.put("泰国", "TH");
        NAME_CODE.put("俄罗斯", "RU");
        NAME_CODE.put("加拿大", "CA");
        NAME_CODE.put("澳大利亚", "AU");
        NAME_CODE.put("澳洲", "AU");
        NAME_CODE.put("爱尔兰", "IE");
        NAME_CODE.put("瑞典", "SE");
        NAME_CODE.put("巴西", "BR");
        NAME_CODE.put("丹麦", "DK");
        NAME_CODE.put("菲律宾", "PH");
        NAME_CODE.put("新加坡", "SG");
        NAME_CODE.put("马来西亚", "MY");
        NAME_CODE.put("荷兰", "NL");
        NAME_CODE.put("比利时", "BE");
        NAME_CODE.put("奥地利", "AT");
        NAME_CODE.put("瑞士", "CH");
        NAME_CODE.put("葡萄牙", "PT");
        NAME_CODE.put("新西兰", "NZ");
        NAME_CODE.put("波兰", "PL");
        NAME_CODE.put("墨西哥", "MX");
        NAME_CODE.put("其它", "OTHER");
        NAME_CODE.put("其他", "OTHER");
        NAME_CODE.put("国产", "CN");
    }

    /** 地区解析结果。 */
    public static final class CountrySel {
        /** 不限 / 全部（不过滤）。 */
        public boolean empty;
        /** 无法识别的选项 → 返回空页。 */
        public boolean impossible;
        /** 位图（> 0 生效）。 */
        public int mask;
        /** 「国外」：country_mask & MASK_CNY == 0 且 country_mask != 0。 */
        public boolean excludeCn;
        /** 「其它」：31 个已知国家之外，服务端不传 with_origin_country，改由客户端白名单判定。 */
        public boolean other;
    }

    /** 解析地区选项（兼容中文名 / 国家代码 / 「华语/欧美/国外」聚合文案）。 */
    public static CountrySel country(String raw) {
        CountrySel sel = new CountrySel();
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty() || isAllLabel(s)) {
            sel.empty = true;
            return sel;
        }
        String upper = s.toUpperCase(Locale.ROOT);
        if ("UK".equals(upper)) upper = "GB";
        if ("USA".equals(upper)) upper = "US";

        // 聚合项优先（防止「美国/欧美/华语」之类的拼接文案误判）
        if (s.contains("国外") || s.contains("海外")) {
            sel.excludeCn = true;
            return sel;
        }
        if (s.contains("华语") || s.contains("港台")) {
            sel.mask = MASK_CNY;
            return sel;
        }
        if (s.contains("欧美")) {
            sel.mask = MASK_OUAMEI;
            return sel;
        }
        // 单国：先精确（代码 / 中文名），再包含匹配（长名优先）
        Integer bit = CODE_BIT.get(upper);
        if (bit != null) {
            sel.mask = 1 << bit;
            if ("OTHER".equals(upper)) sel.other = true;
            return sel;
        }
        String code = NAME_CODE.get(s);
        if (code != null) {
            bit = CODE_BIT.get(code);
            if (bit != null) {
                sel.mask = 1 << bit;
                if ("OTHER".equals(code)) sel.other = true;
                return sel;
            }
        }
        // 文案里夹带国家名（例如「美国剧」「国产」）
        int best = -1;
        String bestName = "";
        for (String name : NAME_CODE.keySet()) {
            if (name.length() > bestName.length() && s.contains(name)) {
                bestName = name;
                best = 1;
            }
        }
        if (best > 0) {
            bit = CODE_BIT.get(NAME_CODE.get(bestName));
            if (bit != null) {
                sel.mask = 1 << bit;
                return sel;
            }
        }
        sel.impossible = true;
        return sel;
    }

    // ---------------- 年代 ----------------

    /** 年代解析结果（min/max 闭区间；-1 表示该侧不限）。 */
    public static final class YearSel {
        public boolean empty;
        public boolean impossible;
        public int min = -1;
        public int max = -1;
    }

    public static YearSel year(String raw) {
        YearSel sel = new YearSel();
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty() || isAllLabel(s)) {
            sel.empty = true;
            return sel;
        }
        String lower = s.toLowerCase(Locale.ROOT).replace(" ", "").replace("\u3000", "");
        // 1) 明确区间：1990–1999 / 1990-1999 / 1990~1999 / 1990～1999（U+2013/U+2014/ASCII -/波浪号）
        int sep = indexOfRangeSep(lower);
        if (sep > 0) {
            String from = lower.substring(0, sep);
            String to = lower.substring(sep + 1);
            if (from.length() == 4 && to.length() == 4 && isDigits(from) && isDigits(to)) {
                int y1 = parseInt(from, -1);
                int y2 = parseInt(to, -1);
                if (y1 >= 1900 && y2 <= 2100 && y1 <= y2) {
                    sel.min = y1;
                    sel.max = y2;
                    return sel;
                }
            }
            sel.impossible = true;
            return sel;
        }
        // 2) 更早：1960–1969 已单列，开放下界上界收到 1959，避免区间重叠
        if (lower.contains("更早")) {
            sel.max = 1959;
            return sel;
        }
        if (lower.contains("1970年前") || lower.contains("1969年前")) {
            sel.max = 1969;
            return sel;
        }
        // 3) 4 位单年（2020 / 2021 / … / 2027 每年一档）
        if (lower.length() == 4 && isDigits(lower)) {
            int y = parseInt(lower, -1);
            if (y >= 1900 && y <= 2100) {
                sel.min = y;
                sel.max = y;
                return sel;
            }
            sel.impossible = true;
            return sel;
        }
        // 4) 旧年代简称向后兼容：2010年代 / 2000年代 / 90年代 / 1990年代 / 60年代 / 2010s / 90s
        if (lower.contains("年代") || lower.endsWith("s")) {
            String digits = onlyDigits(lower);
            if (digits.length() == 4) {
                int base = parseInt(digits, -1);
                if (base >= 1900 && base <= 2100 && base % 10 == 0) {
                    sel.min = base;
                    sel.max = base + 9;
                    return sel;
                }
            } else if (digits.length() == 2) {
                int two = parseInt(digits, -1);
                if (two >= 0 && two <= 99) {
                    int base = two >= 30 ? 1900 + two : 2000 + two;
                    if (base % 10 == 0) {
                        sel.min = base;
                        sel.max = base + 9;
                        return sel;
                    }
                }
            }
        }
        sel.impossible = true;
        return sel;
    }

    /**
     * 自定义起止年份（闭区间，范围 1900..{@link FilterYears#currentYear()}，Asia/Shanghai）：
     * <ul>
     *   <li>两侧均选：拼明确区间 {@code YYYY–YYYY} 交 {@link #year(String)}；</li>
     *   <li>仅起始年：{@code min=起始年, max=-1}（开放上界）；仅结束年：{@code min=-1, max=结束年}（开放下界）；</li>
     *   <li>两空：「不限」→ {@code empty}；越界、非四位年份或起始年 &gt; 结束年 → {@code impossible}（空页）。</li>
     * </ul>
     */
    public static YearSel yearCustom(String start, String end) {
        return yearCustom(start, end, FilterYears.currentYear());
    }

    /** 可注入当前年份的 {@link #yearCustom(String, String)}（便于测试）。 */
    public static YearSel yearCustom(String start, String end, int currentYear) {
        YearSel sel = new YearSel();
        String s = cleanCustomYear(start);
        String e = cleanCustomYear(end);
        if (s.isEmpty() && e.isEmpty()) {
            sel.empty = true;
            return sel;
        }
        int upper = Math.min(FilterYears.MAX_YEAR, Math.max(FilterYears.CUSTOM_MIN_YEAR, currentYear));
        int y1 = -1;
        int y2 = -1;
        if (!s.isEmpty()) {
            if (s.length() != 4 || !isDigits(s)) {
                sel.impossible = true;
                return sel;
            }
            y1 = parseInt(s, -1);
        }
        if (!e.isEmpty()) {
            if (e.length() != 4 || !isDigits(e)) {
                sel.impossible = true;
                return sel;
            }
            y2 = parseInt(e, -1);
        }
        if ((y1 >= 0 && (y1 < FilterYears.CUSTOM_MIN_YEAR || y1 > upper))
                || (y2 >= 0 && (y2 < FilterYears.CUSTOM_MIN_YEAR || y2 > upper))
                || (y1 >= 0 && y2 >= 0 && y1 > y2)) {
            sel.impossible = true;
            return sel;
        }
        if (y1 >= 0 && y2 >= 0) return year(y1 + "\u2013" + y2);
        sel.min = y1;
        sel.max = y2;
        return sel;
    }

    private static String cleanCustomYear(String raw) {
        String s = raw == null ? "" : raw.trim();
        return (s.isEmpty() || isAllLabel(s)) ? "" : s;
    }

    private static int indexOfRangeSep(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u2013' || c == '\u2014' || c == '-' || c == '\uff0d'
                    || c == '~' || c == '\uff5e') return i;
        }
        return -1;
    }

    /**
     * v3.1.21：年代区间（≤2 个选项）→ 合并闭区间。
     * 单选与 {@link #year(String)} 完全一致；两取按年份排序取 min(各项 min) / max(各项 max)，
     * 形成覆盖两个时间期间的连续区间；任一项无法识别 → impossible。
     */
    public static YearSel yearRange(List<String> options) {
        YearSel sel = new YearSel();
        if (options == null || options.isEmpty()) {
            sel.empty = true;
            return sel;
        }
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        YearSel earlier = null;
        List<YearSel> sels = new ArrayList<YearSel>();
        for (String raw : options) {
            YearSel one = year(raw);
            if (one.impossible) {
                YearSel bad = new YearSel();
                bad.impossible = true;
                return bad;
            }
            if (one.empty) continue;
            // v3.1.21-FIX：「更早」(min=-1) 与具体年代互斥，不能与其它年代合并成闭区间
            if (one.min < 0) {
                if (earlier == null || (one.max >= 0 && one.max < earlier.max)) earlier = one;
                continue;
            }
            sels.add(one);
        }
        if (earlier != null) return earlier;
        // 逐年档与明确区间档一律按各自真实年份合并，不再把单年扩展成所属年代
        for (YearSel one : sels) {
            if (one.min < min) min = one.min;
            if (one.max >= 0 && one.max > max) max = one.max;
        }
        if (min == Integer.MAX_VALUE && max == Integer.MIN_VALUE) {
            sel.empty = true;
            return sel;
        }
        sel.min = min == Integer.MAX_VALUE ? -1 : min;
        sel.max = max == Integer.MIN_VALUE ? -1 : max;
        return sel;
    }

    // ---------------- 排序 ----------------

    public static final int SORT_HOT = 0;
    public static final int SORT_YEAR = 1;
    public static final int SORT_SCORE = 2;

    /**
     * 排序识别：兼容 豆瓣.js 的取值 {@code T/R/S}（T=近期热度、R=首映/首播时间、S=高分优先）
     * 与中文文案（近期热度 / 首映时间 / 首播时间 / 高分优先 / 热度 / 评分）。
     * 参数 a 先解析、解析不出再用参数 b —— v3.1.1 审查 M2 起，{@code LocalFilterBuilder} 以
     * {@code sortOf(label, value)} 调用（文案优先、T/R/S 兜底）。
     */
    public static int sortOf(String a, String b) {
        int byA = sortOfSingle(a);
        if (byA >= 0) return byA;
        int byB = sortOfSingle(b);
        return byB >= 0 ? byB : SORT_HOT;
    }

    private static int sortOfSingle(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return -1;
        String lower = s.toLowerCase(Locale.ROOT);
        if ("t".equals(lower)) return SORT_HOT;
        if ("r".equals(lower)) return SORT_YEAR;
        if ("s".equals(lower)) return SORT_SCORE;
        if (s.contains("高分") || s.contains("评分") || s.contains("口碑")) return SORT_SCORE;
        if (s.contains("首映") || s.contains("首播") || s.contains("最新") || s.contains("时间") || s.contains("年份")) {
            return SORT_YEAR;
        }
        if (s.contains("热度") || s.contains("热门") || s.contains("最热")) return SORT_HOT;
        if ("hot".equals(lower) || "rating".equals(lower) || "rank".equals(lower) || "time".equals(lower)
                || "recommend".equals(lower) || "score".equals(lower) || "year".equals(lower)) {
            if ("rating".equals(lower) || "rank".equals(lower) || "score".equals(lower)) return SORT_SCORE;
            if ("time".equals(lower) || "year".equals(lower)) return SORT_YEAR;
            return SORT_HOT;
        }
        return -1;
    }

    // ---------------- 评分（多选并集） ----------------

    /** 评分行文案：不限 / 6～7 / 7～8 / 8～9 / 9以上（左闭右开）。 */
    public static final String[] SCORE_LABELS = {"不限", "6～7", "7～8", "8～9", "9以上"};

    /** 与 SCORE_LABELS 对应的位（0 表示不限）。 */
    public static final int[] SCORE_BITS = {0, 1 << 0, 1 << 1, 1 << 2, 1 << 3};

    /** 位图 → 高亮文案集合。 */
    public static java.util.List<String> scoreLabelsFor(int scoreMask) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (scoreMask == 0) {
            out.add(SCORE_LABELS[0]);
            return out;
        }
        for (int i = 1; i < SCORE_BITS.length; i++) {
            if ((scoreMask & SCORE_BITS[i]) != 0) out.add(SCORE_LABELS[i]);
        }
        return out;
    }

    // ---------------- 通用 ----------------

    public static boolean isAllLabel(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return true;
        return "全部".equals(s) || "全部地区".equals(s) || "全部类型".equals(s) || "全部年代".equals(s)
                || "不限".equals(s) || "全部频道".equals(s) || "所有".equals(s);
    }

    public static boolean isDigits(String s) {
        if (TextUtils.isEmpty(s)) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static String onlyDigits(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isDigit(c)) sb.append(c);
        }
        return sb.toString();
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable ignored) {
            return def;
        }
    }
}
