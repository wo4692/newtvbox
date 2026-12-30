package com.github.tvbox.osc.pin.match;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.SeasonTitle;

import java.util.HashSet;
import java.util.List;

/**
 * v3.1.2 放宽后的片名匹配（替代原 {@code FilterEngine.strictTitleMatch} 严格包含）。
 *
 * <p>先归一去标点/集数后缀，排除 folder 与「解说/预告/花絮/番外」等衍生词（查询自带除外）；
 * 匹配等级 exact(10) / 候选包含查询(6) / 查询包含候选(4，候选长度≥max(2,⌈0.5|q|⌉)) /
 * 字符重合率≥0.6(2)；年份差 0 加 4、≤1 加 2、&gt;1 减 2；每源只取 top1。</p>
 *
 * <p>v3.1.18：查询带季号（第X季 / X季 / S0X / Season X）时，候选必须先通过
 * {@link SeasonTitle#matches(String, String)}（季号一致 + 基名一致）才参与打分，
 * 无季条目与其它季直接排除；查询无季时行为与之前一致。</p>
 *
 * <p>v3.1.25：无 id 片源匹配加强硬约束 —— 年份差 &gt;1 直接排除（不按 ±4 放宽到同名重拍），
 * 候选 type 与查询媒体类型明确冲突时排除；仍沿用 ±1 优先打分与每源 top1 交互形态。</p>
 *
 * <p>v3.1.25 修订：带季场景（查询带季号或{@code meta.season > 0}）豁免年份硬门槛 ——
 * 季播出年与源站节目首播年常差多年，硬排除会误杀并错显「暂无此季」；季号硬约束与类型过滤照常生效。</p>
 */
public final class PinTitleMatch {

    private static final String[] DERIVATIVES = {"解说", "预告", "花絮", "混剪", "速看", "盘点", "精彩片段", "番外"};

    private PinTitleMatch() {
    }

    /** 从单源搜索结果中按匹配分 + 年份优先取 top1；无合格候选返回 null。 */
    public static Movie.Video pickTop(List<Movie.Video> videos, String query, int year) {
        return pickTop(videos, query, year, "");
    }

    /** v3.1.25：带媒体类型硬约束的 top1 选择。 */
    public static Movie.Video pickTop(List<Movie.Video> videos, String query, int year, String workType) {
        return pickTop(videos, query, year, workType, false);
    }

    /** v3.1.25 修订：{@code hasSeasonMeta} 为真（meta.season&gt;0）时同样豁免年份硬门槛。 */
    public static Movie.Video pickTop(List<Movie.Video> videos, String query, int year, String workType,
                                      boolean hasSeasonMeta) {
        if (videos == null || videos.isEmpty()) return null;
        String q = FilterEngine.normalizeTitle(query);
        if (q.length() == 0) return null;
        boolean queryDerivative = hasDerivative(q);
        // v3.1.18：query 带季号时，候选必须季号一致 + 基名一致，否则直接跳过（无季/其它季全排除）
        boolean seasonQuery = SeasonTitle.queryHasSeason(query);
        // v3.1.25 修订：带季场景豁免年份硬门槛（季年 vs 源站节目首播年常差多年）
        boolean seasonGuard = seasonQuery || hasSeasonMeta;
        String wantMedia = mediaTypeOfWorkType(workType);
        Movie.Video best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Movie.Video v : videos) {
            if (v == null || "folder".equals(v.tag) || TextUtils.isEmpty(v.id)) continue;
            if (seasonQuery && !SeasonTitle.matches(query, v.name)) continue;
            // v3.1.25：仅无季场景应用年份差 ≤1 硬门槛（避免同名重拍因片名更工整而压过正确年份）
            if (!seasonGuard && year > 0 && v.year > 0 && Math.abs(v.year - year) > 1) continue;
            // v3.1.25：媒体类型明确冲突时排除（仅双方都能判定类型时生效）
            if (!wantMedia.isEmpty()) {
                String candMedia = mediaTypeOfType(v.type);
                if (!candMedia.isEmpty() && !wantMedia.equals(candMedia)) continue;
            }
            String t = FilterEngine.normalizeTitle(v.name);
            if (t.length() == 0) continue;
            int score = matchScore(q, t, queryDerivative);
            // v3.1.18：带季且已通过季号校验（季号一致 + 基名一致 + 非衍生）→ 至少给「候选包含查询」档。
            // 注意：必须允许 matchScore 返回 0 的情况（如 query「庆余年第二季」vs 候选「庆余年2」：
            // 归一后既不互相包含、字符重合率也仅 0.375），否则阿拉伯数字命名的源会全被丢弃。
            if (seasonQuery && score < 6) score = 6;
            if (score <= 0) continue;
            if (year > 0 && v.year > 0) {
                int diff = Math.abs(v.year - year);
                if (diff == 0) score += 4;
                else if (diff <= 1) score += 2;
                else score -= 2;
            }
            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        return best;
    }

    /** 片库频道 → TMDB 媒体类型；未知返回空串。 */
    private static String mediaTypeOfWorkType(String workType) {
        if (PinConfig.CH_MOVIE.equals(workType)) return "movie";
        if (PinConfig.CH_SERIES.equals(workType) || PinConfig.CH_VARIETY.equals(workType)
                || PinConfig.CH_ANIME.equals(workType)) return "tv";
        return "";
    }

    /** 源站 type → TMDB 媒体类型；无法判定时返回空串（不误杀）。 */
    private static String mediaTypeOfType(String type) {
        String ch = PinText.channelFromType(type);
        return mediaTypeOfWorkType(ch);
    }

    private static int matchScore(String q, String t, boolean queryDerivative) {
        if (t.length() == 0) return 0;
        if (!queryDerivative && hasDerivative(t)) return 0;
        if (q.equals(t)) return 10;
        if (t.contains(q)) return 6;
        int minLen = Math.max(2, (int) Math.ceil(q.length() * 0.5d));
        if (q.contains(t) && t.length() >= minLen) return 4;
        if (t.length() >= 2 && overlapRatio(q, t) >= 0.6d) return 2;
        return 0;
    }

    /** 去重重合字符数 / 两者较长长度（字符重合率）；I3：按实际字符集合计算，零大数组分配。 */
    private static double overlapRatio(String q, String t) {
        if (q.length() < 2 || t.length() < 2) return 0d;
        HashSet<Character> chars = new HashSet<Character>(q.length() * 2);
        for (int i = 0; i < q.length(); i++) chars.add(Character.valueOf(q.charAt(i)));
        int common = 0;
        for (int i = 0; i < t.length(); i++) {
            if (chars.remove(Character.valueOf(t.charAt(i)))) common++;
        }
        int max = Math.max(q.length(), t.length());
        return max <= 0 ? 0d : (double) common / max;
    }

    private static boolean hasDerivative(String normTitle) {
        for (int i = 0; i < DERIVATIVES.length; i++) {
            if (normTitle.contains(DERIVATIVES[i])) return true;
        }
        return false;
    }
}
