package com.github.tvbox.osc.pin.local;

import android.text.TextUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 生成库的题材名 → 位图映射，与 {@code gen_pinlib.py} 的 {@code genre_mask()} / {@code MOVIE_GENRE_MAP} /
 * {@code TV_GENRE_MAP} 严格同契约（{@link #MAPPING_VERSION} 与 meta.mapping_version 对齐）。
 *
 * <p>离线生成时已经把映射结果写进 {@code works.genres_mask}，这里主要给「运行期只有题材名文本」的场景
 * （如原接口/旧片库字段）兜底使用，同时作为契约的自检实现。</p>
 */
public final class LibraryGenreMapper {

    private LibraryGenreMapper() {
    }

    public static final int MAPPING_VERSION = 1;

    private static final HashMap<String, String[]> MOVIE_MAP = new HashMap<>();
    private static final HashMap<String, String[]> TV_MAP = new HashMap<>();

    static {
        // ---- 电影（19 位表） ----
        MOVIE_MAP.put("动作", new String[]{"动作"});
        MOVIE_MAP.put("冒险", new String[]{"冒险"});
        MOVIE_MAP.put("动画", new String[]{"动画"});
        MOVIE_MAP.put("喜剧", new String[]{"喜剧"});
        MOVIE_MAP.put("犯罪", new String[]{"犯罪"});
        MOVIE_MAP.put("纪录", new String[]{"纪录"});
        MOVIE_MAP.put("纪录片", new String[]{"纪录"});
        MOVIE_MAP.put("剧情", new String[]{"剧情"});
        MOVIE_MAP.put("家庭", new String[]{"家庭"});
        MOVIE_MAP.put("奇幻", new String[]{"奇幻"});
        MOVIE_MAP.put("历史", new String[]{"历史"});
        MOVIE_MAP.put("恐怖", new String[]{"恐怖"});
        MOVIE_MAP.put("音乐", new String[]{"音乐"});
        MOVIE_MAP.put("歌舞", new String[]{"音乐"});
        MOVIE_MAP.put("音乐歌舞", new String[]{"音乐"});
        MOVIE_MAP.put("悬疑", new String[]{"悬疑"});
        MOVIE_MAP.put("惊悚", new String[]{"惊悚"});
        MOVIE_MAP.put("悬疑惊悚", new String[]{"悬疑", "惊悚"});
        MOVIE_MAP.put("爱情", new String[]{"爱情"});
        MOVIE_MAP.put("科幻", new String[]{"科幻"});
        MOVIE_MAP.put("电视电影", new String[]{"电视电影"});
        MOVIE_MAP.put("战争", new String[]{"战争"});
        MOVIE_MAP.put("西部", new String[]{"西部"});

        // ---- 剧集（16 位表） ----
        TV_MAP.put("动作", new String[]{"动作冒险"});
        TV_MAP.put("冒险", new String[]{"动作冒险"});
        TV_MAP.put("动作冒险", new String[]{"动作冒险"});
        TV_MAP.put("动画", new String[]{"动画"});
        TV_MAP.put("喜剧", new String[]{"喜剧"});
        TV_MAP.put("犯罪", new String[]{"犯罪"});
        TV_MAP.put("纪录", new String[]{"纪录"});
        TV_MAP.put("纪录片", new String[]{"纪录"});
        TV_MAP.put("剧情", new String[]{"剧情"});
        TV_MAP.put("家庭", new String[]{"家庭"});
        TV_MAP.put("儿童", new String[]{"儿童"});
        TV_MAP.put("少儿", new String[]{"儿童"});
        TV_MAP.put("悬疑", new String[]{"悬疑"});
        TV_MAP.put("新闻", new String[]{"新闻"});
        TV_MAP.put("真人秀", new String[]{"真人秀"});
        TV_MAP.put("脱口秀", new String[]{"脱口秀"});
        TV_MAP.put("科幻", new String[]{"科幻奇幻"});
        TV_MAP.put("奇幻", new String[]{"科幻奇幻"});
        TV_MAP.put("科幻奇幻", new String[]{"科幻奇幻"});
        TV_MAP.put("肥皂剧", new String[]{"肥皂剧"});
        TV_MAP.put("战争", new String[]{"战争政治"});
        TV_MAP.put("战争政治", new String[]{"战争政治"});
        TV_MAP.put("西部", new String[]{"西部"});
    }

    /** 0 = 电影表，其它 = 剧集表。 */
    public static int maskOf(int channel, List<String> genres) {
        if (genres == null || genres.isEmpty()) return 0;
        HashMap<String, String[]> table = channel == 0 ? MOVIE_MAP : TV_MAP;
        int mask = 0;
        for (String raw : genres) {
            String g = raw == null ? "" : raw.trim();
            if (g.isEmpty()) continue;
            String[] mapped = table.get(g);
            if (mapped == null) mapped = table.get(stripSuffix(g));
            if (mapped == null) continue;
            for (String m : mapped) {
                int idx = TmdbGenreZh.indexOf(channel, m);
                if (idx >= 0) mask |= (1 << idx);
            }
        }
        return mask;
    }

    /** 兼容「动作片」「喜剧类」这类带后缀的写法（对应脚本 rstrip('片类')）。 */
    private static String stripSuffix(String g) {
        String s = g;
        while (s.length() > 0 && (s.endsWith("片") || s.endsWith("类"))) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** 供调试/自检：返回映射后的官方中文名列表。 */
    public static List<String> mapNames(int channel, List<String> genres) {
        List<String> out = new ArrayList<>();
        int mask = maskOf(channel, genres);
        List<String> names = TmdbGenreZh.names(channel, mask);
        for (String n : names) {
            if (!TextUtils.isEmpty(n)) out.add(n);
        }
        return out;
    }
}
