package com.github.tvbox.osc.pin.match;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.SeasonTitle;

import java.util.ArrayList;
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
 * 候选 type 与查询媒体类型明确冲突时排除；带季场景豁免年份硬门槛。</p>
 *
 * <p>v3.1.26：新增 {@link #rankCandidates}，按年份置信度分级（HIGH/MEDIUM/GRAY）返回候选列表；
 * 源站缺年份（v.year&lt;=0）或权威年份未知时标 GRAY，绝不静默自动选中，交由右栏并列展示。</p>
 */
public final class PinTitleMatch {

    public static final int CONF_HIGH = 3;
    public static final int CONF_MEDIUM = 2;
    public static final int CONF_GRAY = 1;

    private static final String[] DERIVATIVES = {"解说", "预告", "花絮", "混剪", "速看", "盘点", "精彩片段", "番外"};

    private PinTitleMatch() {
    }

    /** 单个片源候选及其年份置信度（v3.1.26）。 */
    public static final class Candidate {
        public final Movie.Video video;
        public final int score;
        public final int confidence;
        public final int order;

        Candidate(Movie.Video video, int score, int confidence, int order) {
            this.video = video;
            this.score = score;
            this.confidence = confidence;
            this.order = order;
        }

        public int year() {
            return video == null ? 0 : video.year;
        }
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
        List<Candidate> ranked = rankCandidates(videos, query, year, workType, hasSeasonMeta);
        return ranked.isEmpty() ? null : ranked.get(0).video;
    }

    /**
     * v3.1.26：按年份置信度分级返回候选列表（已排序，稳定保序）。
     * <ul>
     *   <li>无季且 year&gt;0：v.year&gt;0 且 |diff|&gt;1 排除；diff==0 → HIGH，diff≤1 → MEDIUM；</li>
     *   <li>v.year&lt;=0（年份未知）或权威年份 year&lt;=0 → GRAY，不静默自动选中；</li>
     *   <li>带季场景豁免年份门槛，保留 {@link SeasonTitle#matches} 季号硬约束与媒体类型冲突排除。</li>
     * </ul>
     */
    public static List<Candidate> rankCandidates(List<Movie.Video> videos, String query, int year,
                                                 String workType, boolean hasSeasonMeta) {
        List<Candidate> out = new ArrayList<Candidate>();
        if (videos == null || videos.isEmpty()) return out;
        String q = FilterEngine.normalizeTitle(query);
        if (q.length() == 0) return out;
        boolean queryDerivative = hasDerivative(q);
        boolean seasonQuery = SeasonTitle.queryHasSeason(query);
        boolean seasonGuard = seasonQuery || hasSeasonMeta;
        String wantMedia = mediaTypeOfWorkType(workType);
        int order = 0;
        for (Movie.Video v : videos) {
            order++;
            if (v == null || "folder".equals(v.tag) || TextUtils.isEmpty(v.id)) continue;
            if (seasonQuery && !SeasonTitle.matches(query, v.name)) continue;
            if (!seasonGuard && year > 0 && v.year > 0 && Math.abs(v.year - year) > 1) continue;
            if (!wantMedia.isEmpty()) {
                String candMedia = mediaTypeOfType(v.type);
                if (!candMedia.isEmpty() && !wantMedia.equals(candMedia)) continue;
            }
            String t = FilterEngine.normalizeTitle(v.name);
            if (t.length() == 0) continue;
            int score = matchScore(q, t, queryDerivative);
            if (seasonQuery && score < 6) score = 6;
            if (score <= 0) continue;
            int diff = -1;
            if (year > 0 && v.year > 0) {
                diff = Math.abs(v.year - year);
                if (diff == 0) score += 4;
                else if (diff <= 1) score += 2;
                else score -= 2;
            }
            int confidence;
            if (seasonGuard) {
                confidence = (diff == 0 || (seasonQuery && diff < 0)) ? CONF_HIGH : CONF_MEDIUM;
            } else if (year <= 0 || v.year <= 0) {
                confidence = CONF_GRAY;
            } else if (diff == 0) {
                confidence = CONF_HIGH;
            } else if (diff <= 1) {
                confidence = CONF_MEDIUM;
            } else {
                confidence = CONF_GRAY;
            }
            out.add(new Candidate(v, score, confidence, order));
        }
        if (out.size() > 1) {
            java.util.Collections.sort(out, new java.util.Comparator<Candidate>() {
                @Override
                public int compare(Candidate a, Candidate b) {
                    if (a.confidence != b.confidence) return b.confidence - a.confidence;
                    int ya = a.year();
                    int yb = b.year();
                    if (ya != yb) {
                        if (ya <= 0) return 1;
                        if (yb <= 0) return -1;
                        int da = year > 0 ? Math.abs(ya - year) : 0;
                        int db = year > 0 ? Math.abs(yb - year) : 0;
                        if (da != db) return da - db;
                        return ya - yb;
                    }
                    if (a.score != b.score) return b.score - a.score;
                    return a.order - b.order;
                }
            });
        }
        return out;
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
