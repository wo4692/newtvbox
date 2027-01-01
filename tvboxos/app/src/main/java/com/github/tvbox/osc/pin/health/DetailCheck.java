package com.github.tvbox.osc.pin.health;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.SeasonTitle;

import java.util.HashSet;
import java.util.Locale;

/**
 * v3.1.40：详情二次校验 —— 判断源站返回的条目是否与简介页权威锚点（片名 / 年份 / 类型 / 季号）
 * 明显矛盾，返回 null 表示无异常，否则返回可展示的原因文案。
 *
 * <p>判定口径（宁可漏判，绝不误杀）：</p>
 * <ul>
 *   <li><b>年份</b>：无季、双方年份都已知且差 &gt;1 → 「年份不符」；</li>
 *   <li><b>类型</b>：{@code v.type} 经 {@link PinText#channelFromType(String)} 与期望值经
 *       {@link WorkMeta#mediaTypeOfWorkType(String)} 同口径映射为 movie/tv，双方已知且不同 → 「类型不符」；</li>
 *   <li><b>片名</b>：{@link FilterEngine#normalizeTitle(String)} 后互含，或 {@link SeasonTitle#matches}
 *       通过，或去季号基名相等 → 通过；否则仅当双方都含 CJK 字符且字符重合率 &lt; 0.34 才判「片名不符」
 *       （任一侧纯英文/数字视为译名，不判死）；任一字段缺失不判死。</li>
 * </ul>
 *
 * <p>本类为纯函数（无状态、无网络、无持久化）。</p>
 */
public final class DetailCheck {

    /** 片名重合率下限：双方都含 CJK 且低于此值才判「片名不符」。 */
    private static final double TITLE_OVERLAP_MIN = 0.34d;

    private DetailCheck() {
    }

    /**
     * 校验源站条目与期望作品身份是否矛盾。
     *
     * @param v              源站详情条目（首个 video）
     * @param expectTitle    期望片名（简介页锚点）
     * @param expectYear     期望年份（0 = 未知）
     * @param expectWorkType 期望类型（workType 频道枚举 或 movie/tv 媒体类型，空 = 未知）
     * @param expectSeason   期望季号（&gt;0 = 带季，年份门槛豁免）
     * @return null 表示无异常；否则返回原因文案（「年份不符」/「类型不符」/「片名不符」）
     */
    public static String mismatch(Movie.Video v, String expectTitle, int expectYear,
                                  String expectWorkType, int expectSeason) {
        if (v == null) return null;

        // 1) 年份：带季豁免；任一侧未知不判
        if (expectSeason <= 0 && v.year > 0 && expectYear > 0
                && Math.abs((long) v.year - (long) expectYear) > 1L) {
            return "年份不符";
        }

        // 2) 类型：双方都映射到 movie/tv 且不同才判
        String expectMedia = expectMedia(expectWorkType);
        String candMedia = candMedia(v.type);
        if (!expectMedia.isEmpty() && !candMedia.isEmpty() && !expectMedia.equals(candMedia)) {
            return "类型不符";
        }

        // 3) 片名
        if (titleCompatible(v.name, expectTitle, expectSeason)) return null;
        return "片名不符";
    }

    /** 期望类型（workType 频道枚举 / movie / tv）→ movie|tv|""；未知返回空串。 */
    private static String expectMedia(String workType) {
        if (TextUtils.isEmpty(workType)) return "";
        String t = workType.trim();
        String low = t.toLowerCase(Locale.ROOT);
        if ("movie".equals(low)) return "movie";
        if ("tv".equals(low) || "teleplay".equals(low) || "drama".equals(low)) return "tv";
        if (PinConfig.CH_SERIES.equals(low) || PinConfig.CH_VARIETY.equals(low)
                || PinConfig.CH_ANIME.equals(low)) {
            return "tv";
        }
        String ch = PinText.channelFromType(t);
        if (ch.isEmpty()) return "";
        return WorkMeta.mediaTypeOfWorkType(ch);
    }

    /** 源站 {@code v.type} → movie|tv|""；无法判定返回空串（不判死）。 */
    private static String candMedia(String type) {
        if (TextUtils.isEmpty(type)) return "";
        String ch = PinText.channelFromType(type);
        if (ch.isEmpty()) return "";
        return WorkMeta.mediaTypeOfWorkType(ch);
    }

    /**
     * 片名是否兼容：归一后互含 / 季号严格匹配 / 去季号基名相等 任一命中即通过；
     * 否则仅当双方都含 CJK 且字符重合率 &lt; 0.34 才判不符。
     */
    private static boolean titleCompatible(String candName, String expectTitle, int expectSeason) {
        String c = FilterEngine.normalizeTitle(candName == null ? "" : candName);
        String e = FilterEngine.normalizeTitle(expectTitle == null ? "" : expectTitle);
        // 任一字段缺失（含归一后为空）不判死
        if (c.isEmpty() || e.isEmpty()) return true;
        if (c.equals(e) || c.contains(e) || e.contains(c)) return true;
        if (!TextUtils.isEmpty(expectTitle) && !TextUtils.isEmpty(candName)
                && SeasonTitle.matches(expectTitle, candName)) {
            return true;
        }
        // 基名（去季号）相等
        String cb = SeasonTitle.parseCandidate(candName == null ? "" : candName, true).baseNorm;
        String eb = SeasonTitle.parseQuery(expectTitle == null ? "" : expectTitle).baseNorm;
        if (!cb.isEmpty() && !eb.isEmpty() && cb.equals(eb)) return true;
        // 任一侧纯英文/数字（译名）不判死；双方都含 CJK 才看字符重合率
        if (!containsCjk(c) || !containsCjk(e)) return true;
        return overlapRatio(c, e) >= TITLE_OVERLAP_MIN;
    }

    /** 是否含 CJK 表意字符。 */
    private static boolean containsCjk(String s) {
        if (TextUtils.isEmpty(s)) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '\u4e00' && ch <= '\u9fff') return true;
        }
        return false;
    }

    /** 去重字符重合率：共有字符数 / 两者较长长度。 */
    private static double overlapRatio(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0d;
        HashSet<Character> chars = new HashSet<Character>(a.length() * 2);
        for (int i = 0; i < a.length(); i++) chars.add(Character.valueOf(a.charAt(i)));
        int common = 0;
        for (int i = 0; i < b.length(); i++) {
            if (chars.remove(Character.valueOf(b.charAt(i)))) common++;
        }
        int max = Math.max(a.length(), b.length());
        return max <= 0 ? 0d : (double) common / max;
    }
}
