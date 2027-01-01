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
 * 矛盾，并区分「强弱两级」结果 {@link Mismatch#strong}。
 *
 * <p>判定口径（宁可漏判，绝不误杀；v3.1.42 进一步收窄）：</p>
 * <ul>
 *   <li><b>年份</b>：<b>只对电影生效</b>（期望类型映射为 movie 且非带季），阈值放宽到 &gt;2 年
 *       （新片/上映年错位容忍 2 年内）；电视剧/综艺/动漫一律豁免（长剧首播年与源站最新季年不同）；</li>
 *   <li><b>类型</b>：只在「双方都映射成功且存在明确 movie↔tv 冲突」时判；任一侧无法映射不判，
 *       涉及动漫/动画的边界（动画电影标「动漫」）也一律豁免；</li>
 *   <li><b>片名</b>：{@link FilterEngine#normalizeTitle(String)} 后互含，或 {@link SeasonTitle#matches}
 *       通过，或去季号基名相等 → 通过；否则仅当双方都含 CJK 且字符重合率 &lt; 0.34 才计
 *       「片名不符」（繁体/港台译名/别名如「肖申克的救赎/刺激1995」重合率低属正常）。</li>
 * </ul>
 *
 * <p>分层处置（<b>永不折叠隐藏片源</b>）：<b>≥2 项矛盾</b> → {@code strong}
 * （健康结论下沉末尾 + 提示，strict 历史直达拦截自动起播）；<b>单项 yearBad / typeBad / titleBad</b>
 * 一律 → {@code soft}（只作右栏 Note 提示，不判 FAILED、不拦 autoPlay）。</p>
 *
 * <p>本类为纯函数（无状态、无网络、无持久化）。</p>
 */
public final class DetailCheck {

    /** 片名重合率下限：双方都含 CJK 且低于此值才判「片名不符」。 */
    private static final double TITLE_OVERLAP_MIN = 0.34d;

    /** v3.1.42 强判门槛：仅矛盾项数 ≥ 2 才 strong；单项 yearBad/typeBad/titleBad 一律 soft。 */
    private static final int STRONG_MIN = 2;

    /** 校验结果：{@code reason} 为可展示原因（多项用「、」连接），{@code strong} 为分层标记。 */
    public static final class Mismatch {
        public final String reason;
        public final boolean strong;

        Mismatch(String reason, boolean strong) {
            this.reason = reason == null ? "" : reason;
            this.strong = strong;
        }
    }

    private DetailCheck() {
    }

    /**
     * 校验源站条目与期望作品身份是否矛盾（v3.1.42：≥2 项矛盾才 strong，单项一律 soft）。
     *
     * @param v              源站详情条目（首个 video）
     * @param expectTitle    期望片名（简介页锚点）
     * @param expectYear     期望年份（0 = 未知）
     * @param expectWorkType 期望类型（workType 频道枚举 或 movie/tv 媒体类型，空 = 未知）
     * @param expectSeason   期望季号（&gt;0 = 带季，年份门槛豁免）
     * @return null 表示无异常；否则返回 {@link Mismatch}（{@code strong} 见类注释分层口径）
     */
    public static Mismatch check(Movie.Video v, String expectTitle, int expectYear,
                                 String expectWorkType, int expectSeason) {
        if (v == null) return null;

        String expectCh = expectChannel(expectWorkType);
        String candCh = candChannel(v.type);
        String expectMedia = expectMedia(expectWorkType);
        String candMedia = mediaTypeOf(candCh);

        // 1) 片名（单项只作 soft：繁体/港台译名重合率低属正常）
        boolean titleBad = !titleCompatible(v.name, expectTitle, expectSeason);

        // 2) 年份：只对电影生效，阈值放宽为 >2（新片/地区上映年错位 2 年内不判）
        boolean yearBad = "movie".equals(expectMedia) && expectSeason <= 0
                && v.year > 0 && expectYear > 0
                && Math.abs((long) v.year - (long) expectYear) > 2L;

        // 3) 类型：只在双方都映射成功且「明确 movie↔tv 冲突」时判；
        //    涉及动漫/动画的边界（动画电影标「动漫」等）一律豁免，避免单项误杀
        boolean animeInvolved = PinConfig.CH_ANIME.equals(expectCh)
                || PinConfig.CH_ANIME.equals(candCh);
        boolean typeBad = !expectMedia.isEmpty() && !candMedia.isEmpty()
                && !expectMedia.equals(candMedia) && !animeInvolved;

        int count = (titleBad ? 1 : 0) + (yearBad ? 1 : 0) + (typeBad ? 1 : 0);
        if (count <= 0) return null;

        // v3.1.42 分层：单项 yearBad / typeBad / titleBad 一律 soft（不判死、不拦起播）；
        // 仅 ≥2 项同时矛盾才判 strong（新片/续集/港台译名/纪录片标综艺不再被单项误杀）
        boolean strong = count >= STRONG_MIN;

        StringBuilder sb = new StringBuilder();
        if (titleBad) append(sb, "片名不符");
        if (yearBad) append(sb, "年份不符");
        if (typeBad) append(sb, "类型不符");
        return new Mismatch(sb.toString(), strong);
    }

    private static void append(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append("、");
        sb.append(part);
    }

    /** 期望类型（workType 频道枚举 / movie / tv）→ movie|tv|""；未知返回空串。 */
    private static String expectMedia(String workType) {
        if (TextUtils.isEmpty(workType)) return "";
        String low = workType.trim().toLowerCase(Locale.ROOT);
        if ("movie".equals(low)) return "movie";
        if ("tv".equals(low) || "teleplay".equals(low) || "drama".equals(low)) return "tv";
        return mediaTypeOf(expectChannel(workType));
    }

    /** 期望类型 → 频道枚举（movie/series/variety/anime）；无法判定返回空串。 */
    private static String expectChannel(String workType) {
        if (TextUtils.isEmpty(workType)) return "";
        String low = workType.trim().toLowerCase(Locale.ROOT);
        if (PinConfig.isKnownChannel(low)) return low;
        if ("movie".equals(low) || "tv".equals(low) || "teleplay".equals(low)
                || "drama".equals(low)) {
            return "";
        }
        return PinText.channelFromType(low);
    }

    /** 源站 {@code v.type} → 频道枚举；无法判定返回空串（不判死）。 */
    private static String candChannel(String type) {
        if (TextUtils.isEmpty(type)) return "";
        return PinText.channelFromType(type);
    }

    private static String mediaTypeOf(String channel) {
        if (TextUtils.isEmpty(channel)) return "";
        return WorkMeta.mediaTypeOfWorkType(channel);
    }

    /**
     * 片名是否兼容：归一后互含 / 季号严格匹配 / 去季号基名相等 任一命中即通过；
     * 否则仅当双方都含 CJK 且字符重合率 &lt; 0.34 才判不符。
     */
    private static boolean titleCompatible(String candName, String expectTitle, int expectSeason) {
        String c = FilterEngine.normalizeTitle(candName == null ? "" : candName);
        String e = FilterEngine.normalizeTitle(expectTitle == null ? "" : expectTitle);
        // 任一字段缺失（含归一后为空）不判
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
        // 任一侧纯英文/数字（译名）不判；双方都含 CJK 才看字符重合率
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
