package com.github.tvbox.osc.pin.local;

import android.text.TextUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * TMDB 官方题材表（中文名 + 固定位序）与题材名归一化工具。
 *
 * <p><b>位序契约</b>：与本地库生成脚本 {@code gen_pinlib.py} 严格一致，
 * {@code genres_mask} 的 bit i 即本表第 i 项；改动位序必须同时提升
 * {@link #MAPPING_VERSION} 并重新生成 {@code assets/pinlib.db.gz}。</p>
 *
 * <ul>
 *   <li>电影 19 位：动作 / 冒险 / 动画 / 喜剧 / 犯罪 / 纪录 / 剧情 / 家庭 / 奇幻 / 历史 /
 *       恐怖 / 音乐 / 悬疑 / 爱情 / 科幻 / 电视电影 / 惊悚 / 战争 / 西部</li>
 *   <li>剧集（含综艺/动画）16 位：动作冒险 / 动画 / 喜剧 / 犯罪 / 纪录 / 剧情 / 家庭 / 儿童 /
 *       悬疑 / 新闻 / 真人秀 / 科幻奇幻 / 肥皂剧 / 脱口秀 / 战争政治 / 西部</li>
 * </ul>
 */
public final class TmdbGenreZh {

    private TmdbGenreZh() {
    }

    /** 与生成脚本 meta.mapping_version 对齐。 */
    public static final int MAPPING_VERSION = 1;

    /** 电影 19 个官方题材（位序即 bit 序）。 */
    public static final String[] MOVIE = {
            "动作", "冒险", "动画", "喜剧", "犯罪", "纪录", "剧情", "家庭", "奇幻", "历史",
            "恐怖", "音乐", "悬疑", "爱情", "科幻", "电视电影", "惊悚", "战争", "西部"
    };

    /** 剧集 16 个官方题材（位序即 bit 序）。 */
    public static final String[] TV = {
            "动作冒险", "动画", "喜剧", "犯罪", "纪录", "剧情", "家庭", "儿童",
            "悬疑", "新闻", "真人秀", "科幻奇幻", "肥皂剧", "脱口秀", "战争政治", "西部"
    };

    /** 与 MOVIE 一一对应的 TMDB genre id。 */
    private static final int[] MOVIE_IDS = {
            28, 12, 16, 35, 80, 99, 18, 10751, 14, 36,
            27, 10402, 9648, 10749, 878, 10770, 53, 10752, 37
    };

    /** 与 TV 一一对应的 TMDB genre id。 */
    private static final int[] TV_IDS = {
            10759, 16, 35, 80, 99, 18, 10751, 10762,
            9648, 10763, 10764, 10765, 10766, 10767, 10768, 37
    };

    /** TMDB genre id → 中文名（movie / tv 合并；同名 id 映射一致）。 */
    private static final HashMap<Integer, String> ID_MAP = new HashMap<>();

    /** 英文 / 变体中文 → 官方中文名（去空串表示无法映射）。 */
    private static final HashMap<String, String> ALIAS = new HashMap<>();

    static {
        for (int i = 0; i < MOVIE.length && i < MOVIE_IDS.length; i++) ID_MAP.put(MOVIE_IDS[i], MOVIE[i]);
        for (int i = 0; i < TV.length && i < TV_IDS.length; i++) ID_MAP.put(TV_IDS[i], TV[i]);

        // 英文 → 中文
        ALIAS.put("action", "动作");
        ALIAS.put("adventure", "冒险");
        ALIAS.put("animation", "动画");
        ALIAS.put("comedy", "喜剧");
        ALIAS.put("crime", "犯罪");
        ALIAS.put("documentary", "纪录");
        ALIAS.put("drama", "剧情");
        ALIAS.put("family", "家庭");
        ALIAS.put("fantasy", "奇幻");
        ALIAS.put("history", "历史");
        ALIAS.put("horror", "恐怖");
        ALIAS.put("music", "音乐");
        ALIAS.put("mystery", "悬疑");
        ALIAS.put("romance", "爱情");
        ALIAS.put("science fiction", "科幻");
        ALIAS.put("sci-fi", "科幻");
        ALIAS.put("sci fi", "科幻");
        ALIAS.put("tv movie", "电视电影");
        ALIAS.put("thriller", "惊悚");
        ALIAS.put("war", "战争");
        ALIAS.put("western", "西部");
        ALIAS.put("action & adventure", "动作冒险");
        ALIAS.put("action and adventure", "动作冒险");
        ALIAS.put("action adventure", "动作冒险");
        ALIAS.put("kids", "儿童");
        ALIAS.put("news", "新闻");
        ALIAS.put("reality", "真人秀");
        ALIAS.put("sci-fi & fantasy", "科幻奇幻");
        ALIAS.put("sci fi & fantasy", "科幻奇幻");
        ALIAS.put("soap", "肥皂剧");
        ALIAS.put("talk", "脱口秀");
        ALIAS.put("war & politics", "战争政治");
        ALIAS.put("war and politics", "战争政治");

        // 中文变体 → 官方中文名
        ALIAS.put("纪录片", "纪录");
        ALIAS.put("记录片", "纪录");
        ALIAS.put("少儿", "儿童");
        ALIAS.put("儿童片", "儿童");
        ALIAS.put("动作与冒险", "动作冒险");
        ALIAS.put("科幻与奇幻", "科幻奇幻");
        ALIAS.put("科幻和奇幻", "科幻奇幻");
        ALIAS.put("战争与政治", "战争政治");
        ALIAS.put("惊悚片", "惊悚");
        ALIAS.put("动画片", "动画");
    }

    /** 0 = 电影表，其它（1） = 剧集表。 */
    public static String[] table(int channel) {
        return channel == 0 ? MOVIE : TV;
    }

    public static boolean isMovie(int channel) {
        return channel == 0;
    }

    /** 位图 → 中文题材名列表（按位序）。 */
    public static List<String> names(int channel, int mask) {
        List<String> out = new ArrayList<>();
        String[] t = table(channel);
        for (int i = 0; i < t.length; i++) {
            if ((mask & (1 << i)) != 0) out.add(t[i]);
        }
        return out;
    }

    /** 中文题材名 → 位序（找不到返回 -1）。 */
    public static int indexOf(int channel, String name) {
        String n = normalizeName(name);
        if (n.isEmpty()) return -1;
        String[] t = table(channel);
        for (int i = 0; i < t.length; i++) {
            if (t[i].equals(n)) return i;
        }
        return -1;
    }

    /** 中文题材名列表 → 位图。 */
    public static int maskOf(int channel, List<String> genres) {
        int mask = 0;
        if (genres == null) return 0;
        for (String g : genres) {
            int idx = indexOf(channel, g);
            if (idx >= 0) mask |= (1 << idx);
        }
        return mask;
    }

    /** 位图 → TMDB 官方 genre id 列表（按位序，供 discover with_genres 复用同一口径）。 */
    public static List<Integer> ids(int channel, int mask) {
        List<Integer> out = new ArrayList<>();
        int[] ids = channel == 0 ? MOVIE_IDS : TV_IDS;
        for (int i = 0; i < ids.length; i++) {
            if ((mask & (1 << i)) != 0) out.add(ids[i]);
        }
        return out;
    }

    /**
     * 单个题材名归一成官方中文名；无法识别返回空串。
     * <p>含 CJK 的未知中文名原样返回（避免误删），纯英文且无映射则丢弃。</p>
     */
    public static String normalizeName(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        String lower = s.toLowerCase(Locale.ROOT);
        String mapped = ALIAS.get(lower);
        if (!TextUtils.isEmpty(mapped)) return mapped;
        if (containsCjk(s)) {
            // 已是官方中文名或未知中文名：统一去空白后返回
            for (String n : MOVIE) if (n.equals(s)) return n;
            for (String n : TV) if (n.equals(s)) return n;
            return s;
        }
        // 纯英文但收录在官方表？不可能（表里全中文）
        return "";
    }

    /**
     * TMDB genres（中文 + 英文残留混合）整体归一成中文官方名列表，去重保序。
     */
    public static List<String> normalize(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String r : raw) {
            String n = normalizeName(r);
            if (n.isEmpty()) continue;
            if (!out.contains(n)) out.add(n);
        }
        return out;
    }

    /**
     * TMDB genre id + 原始名 → 中文名。
     * <p>zh-CN 对 10765/10768/10762 等会返回英文，这里用 id 兜底。</p>
     */
    public static String byId(int id, String rawName) {
        String byName = normalizeName(rawName);
        if (!byName.isEmpty()) return byName;
        String byId = ID_MAP.get(id);
        return byId == null ? "" : byId;
    }

    private static boolean containsCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }
}
