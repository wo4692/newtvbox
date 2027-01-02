package com.github.tvbox.osc.pin.match;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.SeasonTitle;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 长寿剧集「当前季软导向」三层分级（纯函数，不改 {@link SeasonTitle#matches} 的严格语义）。
 *
 * <ul>
 *   <li><b>L1 准确</b>：显式季标 + 季号 == guideSeason + 清洗后基名 == 节目基名 + 非衍生 +
 *       媒体类型不冲突 → CONF_HIGH，每源 top1，排最前，可贴 EXTRA_CANON_SEASON；</li>
 *   <li><b>L2 可屏蔽错误</b>：明确不同季号、衍生剧（基名不等）、衍生词、媒体类型冲突 → 屏蔽；</li>
 *   <li><b>L3 无法判定</b>：无季标全季/合集、范围季标（第20-24季）、{@code S024}、
 *       尾号式（法律与秩序24）→ CONF_GRAY，每源最多 1 条，排 L1 之后，标「未分季」，
 *       不写 work_version、不贴 canon season。</li>
 * </ul>
 *
 * <p>显式季标 L1 豁免年份硬门槛（如《法律与秩序》1991 的 S24 源标 2024），
 * 不因季播出年与节目首播年相差过大而误杀。</p>
 */
public final class SeasonGuide {

    public static final int TIER_L1 = 0;
    public static final int TIER_L3 = 1;
    public static final int TIER_BLOCK = 2;
    public static final String TAG_UNCLASSIFIED = "未分季";

    private static final String[] DERIVATIVES = {
            "解说", "预告", "花絮", "混剪", "速看", "盘点", "精彩片段", "番外"
    };

    private static final Pattern CN_MARKER =
            Pattern.compile("第\\s*([0-9]{1,3}|[零一二三四五六七八九十两]+)\\s*季(?!度)");
    private static final Pattern EN_MARKER =
            Pattern.compile("(?<![a-z0-9])season\\s*(\\d{1,2})(?:e\\d{1,3})?(?![0-9a-z])");
    private static final Pattern S_MARKER =
            Pattern.compile("(?<![a-z0-9])s\\s*(\\d{1,2})(?:e\\d{1,3})?(?![0-9a-z])");
    private static final Pattern DIGIT_SEASON_MARKER =
            Pattern.compile("(?<![0-9a-z])(\\d{1,2})\\s*季(?!度)");
    /** 范围季标、合集标记：仅入 L3，绝不入 L1。 */
    private static final Pattern RANGE_MARKER = Pattern.compile(
            "第?\\d{1,2}\\s*[-~—至到]\\s*第?\\d{1,2}\\s*季"
                    + "|(?:season|s)\\s*\\d{1,2}\\s*[-~—至到]\\s*(?:season\\s*|s\\s*)?\\d{1,2}");
    private static final Pattern COLLECTION_MARKER =
            Pattern.compile("全季|合集|全\\d+季|所有季");
    /** 3 位以上季标（如 S024 / 第024季）超出显式季标识别范围，仅入 L3。 */
    private static final Pattern WEAK_MARKER = Pattern.compile(
            "(?<![a-z0-9])(?:s|season)\\s*\\d{3,}(?![0-9a-z])|第\\s*\\d{3,}\\s*季");
    /** H6：基名清洗噪声（集数/画质/年份/全集等），仅用于本类分级，不动 SeasonTitle。 */
    private static final Pattern NOISE = Pattern.compile(
            "(?:第\\s*\\d{1,4}\\s*集|e\\s*\\d{1,3}|更新至第?\\d+集|全\\d+集|全集|全季|合集|完整版"
                    + "|已完结|完结|(?:19|20)\\d{2}年?|4k|1080p|720p|蓝光|超清|高清"
                    + "|国语|粤语|中字|hd|tc)");

    private SeasonGuide() {
    }

    /** 分级候选（L1/L3 排序后，已过滤 L2）。 */
    public static final class Guided {
        public final Movie.Video video;
        public final int tier;
        public final int confidence;
        public final int score;
        public final int order;

        Guided(Movie.Video video, int tier, int confidence, int score, int order) {
            this.video = video;
            this.tier = tier;
            this.confidence = confidence;
            this.score = score;
            this.order = order;
        }

        public String tag() {
            return tier == TIER_L3 ? TAG_UNCLASSIFIED : "";
        }
    }

    /**
     * 对单个源的搜索结果做三层软导向分级。
     *
     * @param baseName 节目级基名（如「法律与秩序」，非带季标题）
     * @param guideSeason 目标季号
     * @param workType 频道媒体类型（用于 L2 媒体类型冲突）
     */
    public static List<Guided> rankGuided(List<Movie.Video> videos, String baseName,
                                          int guideSeason, String workType) {
        List<Guided> out = new ArrayList<>();
        if (videos == null || videos.isEmpty() || guideSeason <= 0) return out;
        String targetNorm = cleanBaseNorm(baseName, null);
        if (targetNorm.isEmpty()) return out;
        String wantMedia = mediaTypeOfWorkType(workType);
        int order = 0;
        for (Movie.Video v : videos) {
            order++;
            if (v == null || "folder".equals(v.tag) || TextUtils.isEmpty(v.id)) continue;
            String name = v.name == null ? "" : v.name;
            String norm = FilterEngine.normalizeTitle(name);
            if (norm.isEmpty()) continue;
            // L2：衍生词（基名自身自带除外）
            boolean baseDerivative = hasDerivative(FilterEngine.normalizeTitle(baseName));
            if (!baseDerivative && hasDerivative(norm)) continue;
            // L2：媒体类型明确冲突
            if (!wantMedia.isEmpty()) {
                String candMedia = mediaTypeOfType(v.type);
                if (!candMedia.isEmpty() && !wantMedia.equals(candMedia)) continue;
            }
            String low = nfkc(name).toLowerCase(Locale.ROOT);
            int[] span = findExplicitSpan(low);
            boolean rangeOrCollection = RANGE_MARKER.matcher(low).find()
                    || COLLECTION_MARKER.matcher(low).find()
                    || WEAK_MARKER.matcher(low).find();
            SeasonTitle.Parsed parsed = SeasonTitle.parseCandidate(name, true);

            // 基名提取（H6）：显式季标只取季标【之前】的片段；范围/合集/弱季标先剥离整段标记，
            // 避免「第20-24季」被截成「第20」或「S024」污染基名导致误入 L2
            String baseNorm;
            if (rangeOrCollection) {
                String stripped = WEAK_MARKER.matcher(COLLECTION_MARKER.matcher(
                        RANGE_MARKER.matcher(low).replaceAll(" ")).replaceAll(" ")).replaceAll(" ");
                baseNorm = cleanBaseNorm(stripped, null);
            } else if (span != null) {
                baseNorm = cleanBaseNorm(name, span);
            } else if (parsed.hasSeason) {
                baseNorm = FilterEngine.normalizeTitle(parsed.baseNorm);
            } else {
                baseNorm = cleanBaseNorm(name, null);
            }
            // L2：基名不等（衍生剧 / 其它作品）直接屏蔽
            if (!targetNorm.equals(baseNorm)) continue;
            // P0 L2：明确不同季号（如 guide=24、候选「第12季」）属可屏蔽错误，
            // 不落入 L3；范围/合集/弱季标（S024）保留 L3 软导向
            if (!rangeOrCollection && parsed.hasSeason && parsed.season != guideSeason) continue;

            int tier;
            int score;
            if (span != null && !rangeOrCollection && parsed.hasSeason && parsed.season == guideSeason) {
                // L1：显式季标 + 目标季号（年份硬门槛豁免，H5）
                tier = TIER_L1;
                score = 10;
            } else {
                // L3：范围季标、合集、无季标全季、尾号式、S024
                tier = TIER_L3;
                score = 6;
            }
            int confidence = tier == TIER_L1
                    ? PinTitleMatch.CONF_HIGH : PinTitleMatch.CONF_GRAY;
            out.add(new Guided(v, tier, confidence, score, order));
        }
        if (out.size() > 1) {
            Collections.sort(out, new Comparator<Guided>() {
                @Override
                public int compare(Guided a, Guided b) {
                    if (a.tier != b.tier) return a.tier - b.tier;
                    if (a.score != b.score) return b.score - a.score;
                    return a.order - b.order;
                }
            });
        }
        return out;
    }

    /** 原始文本定位最早的显式季标 span（与 SeasonTitle.findExplicitMarker 同源规则）。 */
    private static int[] findExplicitSpan(String low) {
        Pattern[] patterns = {CN_MARKER, EN_MARKER, S_MARKER, DIGIT_SEASON_MARKER};
        int[] best = null;
        for (Pattern p : patterns) {
            Matcher m = p.matcher(low);
            while (m.find()) {
                String g = m.group(1);
                int v = g != null && isAllDigits(g)
                        ? parseIntSafe(g) : chineseToInt(g);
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

    /** H6：只取季标之前的基名并剥离集数/全集/年份噪声；span==null 时清洗整串。 */
    private static String cleanBaseNorm(String raw, int[] span) {
        String low = nfkc(raw).toLowerCase(Locale.ROOT);
        String prefix = span == null ? low : low.substring(0, span[0]);
        String cleaned = NOISE.matcher(prefix).replaceAll(" ");
        return FilterEngine.normalizeTitle(cleaned);
    }

    private static String nfkc(String raw) {
        if (raw == null) return "";
        try {
            return Normalizer.normalize(raw, Normalizer.Form.NFKC);
        } catch (Throwable th) {
            return raw;
        }
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable th) {
            return -1;
        }
    }

    private static boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static int singleDigit(char c) {
        switch (c) {
            case '零': return 0;
            case '一': return 1;
            case '二':
            case '两': return 2;
            case '三': return 3;
            case '四': return 4;
            case '五': return 5;
            case '六': return 6;
            case '七': return 7;
            case '八': return 8;
            case '九': return 9;
            default: return -1;
        }
    }

    private static int chineseToInt(String s) {
        if (s == null || s.isEmpty()) return -1;
        int ten = s.indexOf('十');
        if (ten >= 0) {
            if (s.indexOf('十', ten + 1) >= 0) return -1;
            String left = s.substring(0, ten);
            String right = s.substring(ten + 1);
            int l = left.isEmpty() ? 1 : singleDigit(left.charAt(0));
            int r = right.isEmpty() ? 0 : singleDigit(right.charAt(0));
            if (l < 0 || r < 0) return -1;
            int v = l * 10 + r;
            return (v >= 1 && v <= 99) ? v : -1;
        }
        if (s.length() != 1) return -1;
        int v = singleDigit(s.charAt(0));
        return (v >= 1 && v <= 99) ? v : -1;
    }

    private static boolean hasDerivative(String normTitle) {
        if (TextUtils.isEmpty(normTitle)) return false;
        for (int i = 0; i < DERIVATIVES.length; i++) {
            if (normTitle.contains(DERIVATIVES[i])) return true;
        }
        return false;
    }

    private static String mediaTypeOfWorkType(String workType) {
        if (PinConfig.CH_MOVIE.equals(workType)) return "movie";
        if (PinConfig.CH_SERIES.equals(workType) || PinConfig.CH_VARIETY.equals(workType)
                || PinConfig.CH_ANIME.equals(workType)) return "tv";
        return "";
    }

    private static String mediaTypeOfType(String type) {
        return mediaTypeOfWorkType(PinText.channelFromType(type));
    }
}
