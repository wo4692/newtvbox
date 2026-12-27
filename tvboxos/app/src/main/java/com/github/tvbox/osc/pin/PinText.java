package com.github.tvbox.osc.pin;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 片名归一化工具（后端不下发 {@code normalized_title}，严格匹配需客户端自行归一）。
 * 规则：全半角统一（NFKC）+ 小写 + 去标点 + 去空白。
 */
public final class PinText {

    private PinText() {
    }

    public static String norm(String input) {
        if (TextUtils.isEmpty(input)) return "";
        String s;
        try {
            s = Normalizer.normalize(input, Normalizer.Form.NFKC);
        } catch (Throwable th) {
            s = input;
        }
        s = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    /**
     * 读取 JSON 字符串字段并清理 Android {@code JSONObject.optString} 对 JSON null 返回 "null"
     * 字符串的坑：字段缺失 / 显式 null / 字面量 "null" 统一返回空串。
     */
    public static String jsonStr(JSONObject o, String key) {
        if (o == null || key == null || !o.has(key) || o.isNull(key)) return "";
        String s = o.optString(key, "");
        if (s == null) return "";
        s = s.trim();
        return "null".equalsIgnoreCase(s) ? "" : s;
    }

    public static String jsonStr(JSONArray a, int index) {
        if (a == null || index < 0 || index >= a.length() || a.isNull(index)) return "";
        String s = a.optString(index, "");
        if (s == null) return "";
        s = s.trim();
        return "null".equalsIgnoreCase(s) ? "" : s;
    }

    // ---------------- v3.1.3：源标题清洗 / 年份提取 / 类型推断 ----------------

    private static final Pattern TITLE_BRACKETS =
            Pattern.compile("\\[[^\\]]*\\]|【[^】]*】|\\([^)]*\\)|（[^）]*）");
    private static final Pattern TITLE_DELIMS = Pattern.compile("[._\\-\\s]+");
    private static final Pattern TITLE_YEAR_TOKEN = Pattern.compile("^(19|20)\\d{2}$");
    private static final Pattern TITLE_EPISODE_TOKEN = Pattern.compile(
            "^(第\\s*\\d+\\s*[集话期]|更新至\\s*第?\\s*\\d+\\s*集?|全\\s*\\d+\\s*集|\\d+\\s*集全)$");
    private static final Pattern TITLE_ASCII_TAG = Pattern.compile(
            "(?i)^(hd|bd|hdtv|tc|ts|cam|4k|1080p|720p|2160p|480p|uhd|hdr|bluray|bdrip|webrip|webdl|web-dl|dvdrip|dvd|x264|x265|h264|h265|hevc|aac|remux|dts|ac3|ddp|dd5|10bit|8bit|hdrip)$");
    /** v3.1.3 审查 O-TXT-01：英文季集标记（S01E01 / S01 / Season 1 / EP01）。 */
    private static final Pattern TITLE_SEASON_EPISODE_TOKEN = Pattern.compile(
            "(?i)^(s\\d{1,2}e\\d{1,3}|s\\d{1,2}|season\\s*\\d+|ep?\\d{1,3})$");
    /**
     * v3.1.3 审查 I6：无分隔符后缀（中文源名常见）的字符级尾缀剔除：
     * {@code 流浪地球2国语 / 庆余年第二季1080p / 某片HD国语中字 / 某片S01E01 / 某片Season 1}。
     */
    private static final Pattern TITLE_TAIL_TAG = Pattern.compile(
            "(?i)[\\s._\\-]*(?:(?<![a-z0-9])(?:s\\d{1,2}e\\d{1,3}|s\\d{1,2}|season\\s*\\d+|ep?\\d{1,3}"
                    + "|hd|bd|hdtv|tc|ts|cam|4k|1080p|720p|2160p|480p|uhd|hdr|bluray|bdrip|webrip|webdl|web-dl|dvdrip|dvd|x264|x265|h264|h265|hevc|aac|remux|dts|ac3|ddp|dd5|10bit|8bit|hdrip|(?:19|20)\\d{2}年?)"
                    + "|(?:第\\s*\\d+\\s*[集话期]|更新至\\s*第?\\s*\\d+\\s*集?|全\\s*\\d+\\s*集|\\d+\\s*集全"
                    + "|蓝光|高清|超清|枪版|国语|粤语|中字|双语|双字|中英|字幕|未删减|导演剪辑|全集|完结|更新至))[\\s._\\-]*$");
    private static final Pattern YEAR_PATTERN = Pattern.compile("(?<!\\d)(19\\d{2}|20\\d{2})(?!\\d)");
    private static final String[] TITLE_TAG_ZH = {
            "蓝光", "高清", "超清", "枪版", "国语", "粤语", "中字", "双语", "双字", "中英", "字幕",
            "未删减", "导演剪辑", "全集", "完结", "更新至"
    };

    /**
     * v3.1.3：把播放源片名清洗为适合 TMDB 检索的片名。
     * 去 {@code [..]}/{@code 【..】}/{@code (..)} 内容；按 {@code . _ - 空格} 切段：
     * 前导标签直接丢弃（{@code HD 某片} → {@code 某片}），内容后的标签段跳过（不再整串截断），
     * 标签后的非标签 token 视为噪声截断；最后再做一次字符级尾缀剔除，兼容无分隔符中文后缀
     * （{@code 流浪地球2国语} → {@code 流浪地球2}）。正常英文点号片名（如 The.Matrix.1999）保留。
     */
    public static String cleanTitleForTmdb(String raw) {
        String src = raw == null ? "" : raw;
        String s;
        try {
            s = Normalizer.normalize(src, Normalizer.Form.NFKC);
        } catch (Throwable th) {
            s = src;
        }
        s = s.trim();
        if (s.isEmpty()) return "";
        String stripped = TITLE_BRACKETS.matcher(s).replaceAll(" ").trim();
        String base = stripped.isEmpty() ? s : stripped;
        String[] tokens = TITLE_DELIMS.split(base);
        StringBuilder kept = new StringBuilder();
        boolean sawContent = false;
        boolean sawTag = false;
        for (String token : tokens) {
            if (token == null || token.isEmpty()) continue;
            boolean tag = isTitleTagToken(token);
            if (!sawContent) {
                if (tag) continue;
                sawContent = true;
            } else if (tag) {
                sawTag = true;
                continue;
            } else if (sawTag) {
                // 标签段之后的非标签 token 可能是未知噪声（如 DTS/发布组），截断保证片名干净
                break;
            }
            if (kept.length() > 0) kept.append(' ');
            kept.append(token);
        }
        String out = stripTailTags(kept.toString());
        if (out.isEmpty()) out = stripTailTags(base);
        if (out.isEmpty()) out = stripTailTags(s);
        if (!out.isEmpty()) return out;
        // 结果为空则回退原文（仅去掉尾部空白与分隔符）
        String fallback = trimTrailingSeparators(s);
        return fallback.isEmpty() ? s : fallback;
    }

    private static String stripTailTags(String src) {
        String out = trimTrailingSeparators(src);
        for (int guard = 0; guard < 8 && !out.isEmpty(); guard++) {
            Matcher m = TITLE_TAIL_TAG.matcher(out);
            if (!m.find()) break;
            if (m.start() <= 0) {
                out = "";
                break;
            }
            out = trimTrailingSeparators(out.substring(0, m.start()));
        }
        return out;
    }

    private static boolean isTitleTagToken(String token) {
        String t = token.trim();
        if (t.isEmpty()) return false;
        if (TITLE_YEAR_TOKEN.matcher(t).matches()) return true;
        if (t.length() == 5 && t.endsWith("年") && TITLE_YEAR_TOKEN.matcher(t.substring(0, 4)).matches()) {
            return true;
        }
        if (TITLE_EPISODE_TOKEN.matcher(t).matches()) return true;
        if (TITLE_SEASON_EPISODE_TOKEN.matcher(t).matches()) return true;
        String lower = t.toLowerCase(Locale.ROOT);
        if (TITLE_ASCII_TAG.matcher(lower).matches()) return true;
        if (lower.contains("1080p") || lower.contains("720p") || lower.contains("2160p")
                || lower.contains("480p") || lower.contains("4k") || lower.contains("hdtv")
                || lower.contains("bluray") || lower.contains("webrip")) {
            return true;
        }
        for (String w : TITLE_TAG_ZH) {
            if (t.contains(w)) return true;
        }
        return false;
    }

    private static String trimTrailingSeparators(String s) {
        String out = s == null ? "" : s.trim();
        while (out.endsWith(".") || out.endsWith("_") || out.endsWith("-")) {
            out = out.substring(0, out.length() - 1).trim();
        }
        return out;
    }

    /** v3.1.3：从源片名提取 1900..(当前年+1) 的 4 位年份，无则返回 0。 */
    public static int extractYear(String raw) {
        if (TextUtils.isEmpty(raw)) return 0;
        String s;
        try {
            s = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        } catch (Throwable th) {
            s = raw;
        }
        int maxYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1;
        Matcher m = YEAR_PATTERN.matcher(s);
        while (m.find()) {
            try {
                int y = Integer.parseInt(m.group());
                if (y >= 1900 && y <= maxYear) return y;
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    /**
     * v3.1.3：源 {@code Movie.Video.type/seedType} → 片库频道枚举（{@link PinConfig#CH_*}），未知返回空串。
     */
    public static String channelFromType(String raw) {
        String t = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return "";
        if (t.contains("动画") || t.contains("动漫") || t.contains("番剧")) return PinConfig.CH_ANIME;
        if (t.contains("综艺") || t.contains("真人秀") || t.contains("脱口秀")
                || t.contains("晚会") || t.contains("纪录")) {
            return PinConfig.CH_VARIETY;
        }
        if (t.contains("电视剧") || t.contains("连续剧") || t.contains("剧集")
                || t.contains("国产剧") || t.contains("美剧") || t.contains("韩剧")
                || t.contains("日剧") || t.contains("港剧") || t.contains("台剧")
                || t.endsWith("剧")) {
            return PinConfig.CH_SERIES;
        }
        if (t.contains("电影") || t.endsWith("片")) return PinConfig.CH_MOVIE;
        return "";
    }

    /**
     * 审查 N2：把异常文案收敛成可展示给用户的友好提示。
     * 过长 / 含 HTML、JSON、URL 等「非人话」内容时统一回落到 fallback。
     */
    public static String friendlyError(String raw, String fallback) {
        String fb = TextUtils.isEmpty(fallback) ? "网络或服务异常，请重试" : fallback;
        String m = raw == null ? "" : raw.trim();
        if (m.isEmpty()) return fb;
        if (m.length() > 40) return fb;
        if (m.indexOf('<') >= 0 || m.indexOf('>') >= 0 || m.indexOf('{') >= 0
                || m.indexOf("http") >= 0 || m.indexOf("www.") >= 0) {
            return fb;
        }
        return m;
    }
}
