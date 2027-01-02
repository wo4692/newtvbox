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
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
 *
 * <p>v3.1.29 B1/B2：无季且权威年份已知时，源站 {@code v.year<=0} 也从片名提取<b>强版本标记年份</b>，
 * 与权威年份差 &gt;1 直接排除（如「完美无瑕2007」「(2007)」「2007版」不得混入 1999 右栏），
 * 片名自带的合法年份（如「2007太空之旅」「2001太空漫游」「大话西游之2007」「1984」）不误杀；
 * 带季场景豁免不变。</p>
 *
 * <p>v3.1.55：无季守卫仅识别结构化续集标记（尾端独立 1-2 位数字、第N部不含第1部、第N季、
 * part N、续集、NFKC 后独立罗马数字 ii~viii，以及查询后分隔符副标题）；先剥离画质/规格词与
 * 4 位年份再判定，避免误杀「阿凡达3D」「星际穿越HDR10」「碟中谍1996」「碟中谍第1部」。
 * 查询显式带续集号时只放行同号续集，不对查询中任意数字 2-9 关闸。</p>
 */
public final class PinTitleMatch {

    public static final int CONF_HIGH = 3;
    public static final int CONF_MEDIUM = 2;
    public static final int CONF_GRAY = 1;

    private static final String[] DERIVATIVES = {"解说", "预告", "花絮", "混剪", "速看", "盘点", "精彩片段", "番外"};
    /**
     * v3.1.29 S1：仅识别强版本标记形态的年份 —— (2007) / [2007] / 【2007】 / 2007版 / ·2007 / -2007 /
     * 分隔符或标题末尾 2007；附加第二分支兼容「完美无瑕2007」这类无分隔符尾缀版本标记，
     * 同时以「之」和纯 4 位年份片名门控排除「大话西游之2007」「1984」等片名自身年份。
     */
    private static final Pattern VERSION_YEAR = Pattern.compile(
            "(?:(?<=[(（\\[【·\\-—\\s])|^)((?:19|20)\\d{2})(?=[)）\\]】\\s·\\-—]|版|$)"
                    + "|(?<=[^\\d之])((?:19|20)\\d{2})(?=版|$)");

    /** 画质/规格词：判续集前先剥离，避免「3D」「HDR10」中的数字被当成续集号。 */
    private static final Pattern QUALITY_SPEC = Pattern.compile(
            "(?i)(?:3d|hdr\\d*|4k|2k|sd|uhd|imax|杜比|蓝光)");
    /** 4 位年份（如「碟中谍1996」「2001太空漫游」）不属于续集号。 */
    private static final Pattern YEAR_FOUR = Pattern.compile("(?:19|20)\\d{2}");

    /** 结构化续集标记：尾端独立 1-2 位数字（2-9 / 10-19）。 */
    private static final Pattern TAIL_SEQUEL_NUMBER = Pattern.compile("(?<!\\d)(?:[2-9]|1\\d)(?!\\d)$");
    /** 第N部：不含「第1部 / 第一部」（本部不是续集）。 */
    private static final Pattern CN_PART_SEQUEL = Pattern.compile("第(?:[二三四五六七八九十]|[2-9]|1\\d)+部");
    /** 第N季（第2季及以后）。 */
    private static final Pattern CN_SEASON_SEQUEL = Pattern.compile("第[2-9]季");
    /** part N。 */
    private static final Pattern PART_SEQUEL = Pattern.compile("(?i)part\\s*(\\d+)");
    /** NFKC 后的独立罗马数字 ii~viii（「Ⅱ」已归一为「ii」）。 */
    private static final Pattern ROMAN_SEQUEL = Pattern.compile(
            "(?<![a-z])(ii|iii|iv|v|vi|vii|viii)(?![a-z])", Pattern.CASE_INSENSITIVE);
    /** 查询后紧跟分隔符的副标题（如「碟中谍：最终清算」）。 */
    private static final Pattern SUBTITLE_SEPARATOR = Pattern.compile("^[:：\\-—·\\s]+");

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
            // v3.1.29 B1/B2/S1：v.year>0 的既有硬排除不变；v.year<=0 时仅对强版本标记年份硬排除，
            // 防止「完美无瑕2007」等错版 GRAY 条目进入 1999 右栏，且不误杀片名自带合法年份。
            if (!seasonGuard && year > 0) {
                int candidateYear = v.year;
                if (candidateYear <= 0) candidateYear = versionYearInName(v.name);
                if (candidateYear > 0 && Math.abs((long) candidateYear - (long) year) > 1) continue;
            }
            if (!wantMedia.isEmpty()) {
                String candMedia = mediaTypeOfType(v.type);
                if (!candMedia.isEmpty() && !wantMedia.equals(candMedia)) continue;
            }
            String t = FilterEngine.normalizeTitle(v.name);
            if (t.length() == 0) continue;
            if (!seasonGuard && sequelGuardExcludes(query, v.name, q, t)) continue;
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

    /** 归一化后先剥离画质/规格词与 4 位年份，再判续集。 */
    private static String stripSpecAndYear(String normTitle) {
        if (normTitle == null || normTitle.isEmpty()) return "";
        String withoutSpec = QUALITY_SPEC.matcher(normTitle).replaceAll("");
        return YEAR_FOUR.matcher(withoutSpec).replaceAll("");
    }

    /**
     * 提取结构化续集号：-1 = 无结构化续集标记；0 = 含「续集」但无数字；&gt;0 = 续集号。
     * 不对查询中任意 2-9 数字关闸（如「2001太空漫游」的年份数字不会触发）。
     */
    private static int sequelNumber(String normTitle) {
        String s = stripSpecAndYear(normTitle);
        if (s.isEmpty()) return -1;
        int num = -1;
        Matcher roman = ROMAN_SEQUEL.matcher(s);
        if (roman.find()) num = romanValue(roman.group(1));
        Matcher part = PART_SEQUEL.matcher(s);
        if (part.find()) {
            try {
                num = Integer.parseInt(part.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        Matcher cnPart = CN_PART_SEQUEL.matcher(s);
        if (cnPart.find()) {
            String partText = cnPart.group();
            int n = cnNumber(partText.substring(1, partText.length() - 1));
            if (n > 0) num = n;
        }
        Matcher cnSeason = CN_SEASON_SEQUEL.matcher(s);
        if (cnSeason.find()) {
            num = Integer.parseInt(String.valueOf(cnSeason.group().charAt(1)));
        }
        Matcher tail = TAIL_SEQUEL_NUMBER.matcher(s);
        if (tail.find()) {
            try {
                int n = Integer.parseInt(tail.group());
                if (num < 0) num = n;
            } catch (NumberFormatException ignored) {
            }
        }
        if (s.contains("续集")) return num >= 0 ? num : 0;
        return num;
    }

    private static int romanValue(String roman) {
        String r = roman.toLowerCase(Locale.ROOT);
        if (r.equals("ii")) return 2;
        if (r.equals("iii")) return 3;
        if (r.equals("iv")) return 4;
        if (r.equals("v")) return 5;
        if (r.equals("vi")) return 6;
        if (r.equals("vii")) return 7;
        if (r.equals("viii")) return 8;
        return -1;
    }

    private static int cnNumber(String s) {
        if (s == null || s.isEmpty()) return 0;
        char first = s.charAt(0);
        if (first >= '0' && first <= '9') {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        int total = 0;
        int digit = 0;
        for (int i = 0; i < s.length(); i++) {
            int v = cnDigit(s.charAt(i));
            if (v < 0) return 0;
            if (v == 10) {
                total += (digit == 0 ? 1 : digit) * 10;
                digit = 0;
            } else {
                digit = v;
            }
        }
        return total + digit;
    }

    private static int cnDigit(char c) {
        switch (c) {
            case '二': return 2;
            case '三': return 3;
            case '四': return 4;
            case '五': return 5;
            case '六': return 6;
            case '七': return 7;
            case '八': return 8;
            case '九': return 9;
            case '十': return 10;
            default: return -1;
        }
    }

    /** 查询为普通片名时，候选在查询余串中出现结构化续集标记即排除。 */
    private static boolean hasSequelInTail(String qClean, String tClean) {
        int idx = tClean.indexOf(qClean);
        if (idx < 0) return false;
        String tail = tClean.substring(idx + qClean.length());
        return !tail.isEmpty() && sequelNumber(tail) >= 0;
    }

    /** 查询后紧跟分隔符且带非年份、非画质副标题（如「碟中谍：最终清算」）视为续集变体。 */
    private static boolean hasSequelSubtitle(String rawQuery, String rawName) {
        if (rawQuery == null || rawName == null) return false;
        String q = rawQuery.trim();
        String t = rawName.trim();
        if (q.isEmpty() || t.length() <= q.length()) return false;
        if (!t.regionMatches(true, 0, q, 0, q.length())) return false;
        String rest = t.substring(q.length());
        Matcher sep = SUBTITLE_SEPARATOR.matcher(rest);
        if (!sep.find()) return false;
        String subtitle = rest.substring(sep.end()).trim();
        return !stripSpecAndYear(FilterEngine.normalizeTitle(subtitle)).isEmpty();
    }

    /**
     * 无季续集守卫：查询显式带续集号时仅放行同号续集（不整体关闭守卫）；
     * 普通片名查询则排除余串中的结构化续集与分隔符副标题。
     */
    private static boolean sequelGuardExcludes(String rawQuery, String rawName,
                                               String normQuery, String normName) {
        int qSeq = sequelNumber(normQuery);
        int tSeq = sequelNumber(normName);
        if (qSeq >= 0) return tSeq != qSeq;
        return hasSequelInTail(stripSpecAndYear(normQuery), stripSpecAndYear(normName))
                || hasSequelSubtitle(rawQuery, rawName);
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

    /**
     * v3.1.29 S1：从片名提取强版本标记年份（1930~2099），如「完美无瑕2007」「(2007)」「2007版」
     * 「·2007」「-2007」「末尾 2007」；片名自带年份（「2007太空之旅」「2001太空漫游」「大话西游之2007」「1984」）
     * 与纯 4 位年份片名返回 0，避免误杀合法片源或误清跨源续播键。
     * 供右栏年份硬排除与 {@code WorkDetailActivity.playDirect} 进度键冲突判定复用。
     */
    public static int versionYearInName(String name) {
        if (TextUtils.isEmpty(name)) return 0;
        String trimmed = name.trim();
        if (trimmed.matches("(?:19|20)\\d{2}")) return 0;
        Matcher m = VERSION_YEAR.matcher(name);
        if (!m.find()) return 0;
        try {
            int y = Integer.parseInt(m.group());
            return y >= 1930 && y <= 2099 ? y : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
