package com.github.tvbox.osc.pin.meta;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.util.SeasonTitle;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * v3.1.21：跨片源续播规范化进度键（纯 Java 工具类，无 Android 视图依赖）。
 *
 * <p>目标：同一部影片（或同一季同一集 / 同一部合集的第 N 部分）在不同片源、不同线路、不同清晰度下
 * 共享同一个 {@link com.github.tvbox.osc.cache.CacheManager} 进度键，避免换源后从头播放。</p>
 *
 * <pre>
 * film  = tmdbId &gt; 0 ? (mediaType 已知 ? "tmdb:" + mediaType + ":" + tmdbId : "tmdb:" + tmdbId)
 *       : year &gt; 0   ? "ty:" + norm(name) + ":" + year
 *       :               legacy(v, flag, idx)        // 无 tmdbId 且无年份，退回旧键防同名跨年误共享
 * season = canonSeason &gt; 0 ? canonSeason : 片名/分集名中的第X季|S\d+|Season X，否则 0
 * entry  = 有季：S?E?(\d+)|第(\d+)集|尾数字 → "e:&lt;n&gt;"，否则 "n:&lt;归一分集名&gt;"
 *          无季：罗马/中文/阿拉伯数字分集号 → "p:&lt;n&gt;"，否则 "n:&lt;去前缀/年份/标点后的 norm(分集名)&gt;"
 * key    = film + "|s" + season + "|" + entry
 * </pre>
 *
 * <p>{@link #legacy(VodInfo, String, int)} 保留原版片源键，供字幕/歌词/弹幕缓存继续使用，
 * 以及进度键从旧源一次性迁移到规范键。</p>
 */
public final class ProgressKey {

    private static final Pattern EP_SE =
            Pattern.compile("(?i)(?:^|[^a-z0-9])(?:s\\d{1,2}\\s*)?e\\s*(\\d{1,4})(?![0-9a-z])");
    private static final Pattern EP_CN =
            Pattern.compile("第\\s*(\\d{1,4})\\s*[集话期]");
    private static final Pattern EP_EN =
            Pattern.compile("(?i)(?:^|[^a-z0-9])(?:ep|episode)\\s*(\\d{1,4})(?![0-9a-z])");
    private static final Pattern EP_TAIL =
            Pattern.compile("(?:^|[^0-9a-z])(\\d{1,3})\\s*$");

    private static final Pattern PART_CN =
            Pattern.compile("第\\s*([0-9]+|[一二三四五六七八九十]+|[IVXLCDM]+)\\s*[部集卷篇章部分]");
    private static final Pattern PART_EN =
            Pattern.compile("(?i)(?:^|[^a-z0-9])(?:part|chapter|vol)\\.?\\s*([ivxlcdm]+|\\d{1,2})(?![0-9a-z])");
    private static final Pattern PART_ROMAN_TAIL =
            Pattern.compile("(?i)(?<![a-z0-9])([ivxlcdm]{1,5})\\s*$");
    private static final Pattern PART_DIGIT_TAIL =
            Pattern.compile("(?:^|[^0-9])(\\d{1,2})\\s*$");
    private static final Pattern PART_CN_TAIL =
            Pattern.compile("([一二三四五六七八九十])\\s*$");

    private static final Pattern BRACKETS =
            Pattern.compile("\\[[^\\]]*\\]|【[^】]*】|\\([^)]*\\)|（[^）]*）");
    private static final Pattern NOISE =
            Pattern.compile("(?i)(?:\\b(?:hd|bd|hdtv|tc|ts|cam|4k|1080p|720p|2160p|480p|uhd|hdr|bluray|"
                    + "bdrip|webrip|webdl|web-dl|dvdrip|dvd|x264|x265|h264|h265|hevc|aac|remux|dts|ac3|"
                    + "dd5|10bit|8bit|hdrip|part|chapter|vol)\\b|国语|粤语|中字|双语|双字|中英|字幕|"
                    + "未删减|导演剪辑|蓝光|高清|超清|枪版|完整版|正片|全集|完结|更新至|"
                    + "(?:19|20)\\d{2}年?|第\\s*(?:\\d{1,3}|[一二三四五六七八九十]+|[IVXLCDM]+)\\s*[部集卷篇章部分])");

    private ProgressKey() {
    }

    /** 原版片源进度键（按源 + 线路 + 集名，供字幕/歌词/弹幕缓存与旧键迁移使用）。 */
    public static String legacy(VodInfo v, String flag, int idx) {
        StringBuilder sb = new StringBuilder();
        if (v != null) {
            sb.append(v.sourceKey == null ? "" : v.sourceKey)
                    .append(v.id == null ? "" : v.id);
        }
        sb.append(flag == null ? "" : flag).append(idx);
        if (v != null) sb.append(seriesName(v, flag, idx));
        return sb.toString();
    }

    /** 规范化跨源续播键；无 tmdbId 且无年份时退回 {@link #legacy}。 */
    public static String build(VodInfo v, String flag, int idx) {
        return buildInternal(v, flag, idx, true);
    }

    /** v3.1.26：旧 tmdb 命名空间键（不含 mediaType），仅用于兼容迁移 v3.1.21~25 历史进度。 */
    public static String buildLegacyTmdb(VodInfo v, String flag, int idx) {
        return buildInternal(v, flag, idx, false);
    }

    private static String buildInternal(VodInfo v, String flag, int idx, boolean namespaced) {
        if (v == null) return legacy(null, flag, idx);
        long tmdbId = v.canonTmdbId > 0 ? v.canonTmdbId : 0L;
        int year = v.canonYear > 0 ? v.canonYear : v.year;
        String name = v.name == null ? "" : v.name;
        String series = seriesName(v, flag, idx);

        String film;
        if (tmdbId > 0) {
            // v3.1.26：movie/tv id 命名空间隔离（约 392 个同号冲突）；mediaType 未知时沿用旧键
            String mt = namespaced ? mediaTypeOf(v.canonMediaType) : "";
            film = mt.isEmpty() ? ("tmdb:" + tmdbId) : ("tmdb:" + mt + ":" + tmdbId);
        } else if (year > 0) {
            // v3.1.25 修订：保持 v3.1.21 跨片源规范键，禁止切断无 tmdbId 场景的跨源续播；
            // 同名同年隔离由 canonTmdbId 覆盖率与简介页身份锁定保障（不产生 sv: 键）
            film = "ty:" + PinText.norm(name) + ":" + year;
        } else {
            return legacy(v, flag, idx);
        }

        int season = v.canonSeason > 0 ? v.canonSeason : 0;
        if (season <= 0) {
            season = seasonOf(name, series);
        }
        String entry = season > 0 ? seasonEntry(series, name) : movieEntry(series, name);
        return film + "|s" + season + "|" + entry;
    }

    private static String mediaTypeOf(String raw) {
        if (raw == null) return "";
        return "movie".equals(raw) || "tv".equals(raw) ? raw : "";
    }

    private static String seriesName(VodInfo v, String flag, int idx) {
        List<VodInfo.VodSeries> list = v.seriesMap == null ? null : v.seriesMap.get(flag);
        if (list == null || idx < 0 || idx >= list.size()) return "";
        VodInfo.VodSeries s = list.get(idx);
        return s == null || s.name == null ? "" : s.name;
    }

    /** 只识别显式季标记（第X季 / S\d+ / Season X），不把末尾集号误当季号。 */
    private static int seasonOf(String name, String series) {
        SeasonTitle.Parsed p = SeasonTitle.parseCandidate(name, false);
        if (p.hasSeason && p.season > 0) return p.season;
        p = SeasonTitle.parseCandidate(series, false);
        if (p.hasSeason && p.season > 0) return p.season;
        return 0;
    }

    private static String seasonEntry(String series, String name) {
        int ep = episodeOf(series);
        if (ep <= 0) ep = episodeOf(name);
        if (ep > 0) return "e:" + ep;
        return "n:" + normalizeEntry(series.isEmpty() ? name : series);
    }

    private static int episodeOf(String text) {
        if (TextUtils.isEmpty(text)) return -1;
        Matcher m = EP_SE.matcher(text);
        if (m.find()) return parseNum(m.group(1));
        m = EP_CN.matcher(text);
        if (m.find()) return parseNum(m.group(1));
        m = EP_EN.matcher(text);
        if (m.find()) return parseNum(m.group(1));
        m = EP_TAIL.matcher(text.trim());
        if (m.find()) return parseNum(m.group(1));
        return -1;
    }

    private static String movieEntry(String series, String name) {
        int part = partOf(series);
        if (part <= 0) part = partOf(name);
        if (part > 0) return "p:" + part;
        return "n:" + normalizeEntry(series.isEmpty() ? name : series);
    }

    /** 电影合集分集号：罗马 / 中文 / 阿拉伯数字；无数字返回 -1。 */
    private static int partOf(String text) {
        if (TextUtils.isEmpty(text)) return -1;
        Matcher m = PART_CN.matcher(text);
        if (m.find()) return parseNum(m.group(1));
        m = PART_EN.matcher(text);
        if (m.find()) return parseNum(m.group(1));
        m = PART_ROMAN_TAIL.matcher(text.trim());
        if (m.find()) return romanToInt(m.group(1));
        m = PART_DIGIT_TAIL.matcher(text.trim());
        if (m.find()) return parseNum(m.group(1));
        m = PART_CN_TAIL.matcher(text.trim());
        if (m.find()) return chineseToInt(m.group(1));
        return -1;
    }

    private static String normalizeEntry(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String s;
        try {
            s = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        } catch (Throwable th) {
            s = raw;
        }
        s = BRACKETS.matcher(s).replaceAll(" ");
        s = NOISE.matcher(s).replaceAll(" ");
        return PinText.norm(s);
    }

    private static int parseNum(String raw) {
        if (TextUtils.isEmpty(raw)) return -1;
        String s = raw.trim();
        if (isDigits(s)) {
            try {
                int v = Integer.parseInt(s);
                return v > 0 && v <= 999 ? v : -1;
            } catch (Throwable ignored) {
                return -1;
            }
        }
        if (isRoman(s)) return romanToInt(s);
        return chineseToInt(s);
    }

    private static boolean isDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return s.length() > 0;
    }

    private static boolean isRoman(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ("IVXLCDM".indexOf(c) < 0) return false;
        }
        return true;
    }

    private static int romanToInt(String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!isRoman(s)) return -1;
        int total = 0;
        int prev = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            int cur = romanValue(s.charAt(i));
            if (cur < 0) return -1;
            if (cur < prev) total -= cur;
            else total += cur;
            prev = cur;
        }
        // v3.1.21-FIX：只接受规范罗马数字（1~30），排除 DVD/VV/D/IL 等媒体标签或非法组合
        if (total <= 0 || total > 30 || !intToRoman(total).equals(s)) return -1;
        return total;
    }

    private static String intToRoman(int n) {
        StringBuilder sb = new StringBuilder();
        while (n >= 10) {
            sb.append('X');
            n -= 10;
        }
        if (n == 9) return sb.append("IX").toString();
        if (n >= 5) {
            sb.append('V');
            n -= 5;
        }
        for (int i = 0; i < n; i++) sb.append('I');
        return sb.toString();
    }

    private static int romanValue(char c) {
        switch (c) {
            case 'I': return 1;
            case 'V': return 5;
            case 'X': return 10;
            case 'L': return 50;
            case 'C': return 100;
            case 'D': return 500;
            case 'M': return 1000;
            default: return -1;
        }
    }

    private static int chineseToInt(String raw) {
        if (TextUtils.isEmpty(raw)) return -1;
        int total = 0;
        int cur = 0;
        for (int i = 0; i < raw.length(); i++) {
            int d = chineseDigit(raw.charAt(i));
            if (d < 0) return -1;
            if (d == 10) {
                total += (cur == 0 ? 1 : cur) * 10;
                cur = 0;
            } else {
                cur = d;
            }
        }
        int v = total + cur;
        return v > 0 && v <= 99 ? v : -1;
    }

    private static int chineseDigit(char c) {
        switch (c) {
            case '零': return 0;
            case '一': return 1;
            case '二': case '两': return 2;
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
}
