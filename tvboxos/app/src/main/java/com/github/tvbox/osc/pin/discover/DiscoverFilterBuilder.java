package com.github.tvbox.osc.pin.discover;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.pin.local.FilterMaps;
import com.github.tvbox.osc.pin.local.LocalCategory;
import com.github.tvbox.osc.pin.local.LocalFilterBuilder;
import com.github.tvbox.osc.pin.local.LocalFilterQuery;
import com.github.tvbox.osc.pin.local.TmdbGenreZh;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 筛选面板状态 → TMDB discover {@link DiscoverQuery}：复用 {@code LocalCategory} / {@code FilterMaps} /
 * {@code LocalFilterBuilder} / {@code TmdbGenreZh} 的既有解析口径，不读取本地库 genres_mask / country_mask。
 */
public final class DiscoverFilterBuilder {

    /** 电视剧频道剔除综艺 / 脱口秀 / 新闻（TMDB without_genres 竖线 OR NOT + 客户端兜底）。 */
    private static final List<Integer> VARIETY_GENRES =
            Arrays.asList(10764, 10767, 10763);

    private DiscoverFilterBuilder() {
    }

    public static DiscoverQuery build(MovieSort.SortData s, int pinCat) {
        boolean movie = pinCat != LocalCategory.TV;
        DiscoverQuery.Builder b = new DiscoverQuery.Builder().movie(movie);

        if (s == null) {
            // 默认动画模式 0（不显示动画片）：服务端下发 without_genres=16，与客户端 animationMode=0 校验同口径；
            // 频道为 CH_MOVIE / CH_TV_ALL，不需要额外剔除综艺
            return b.withoutGenres(Collections.singletonList(DiscoverParser.GENRE_ANIMATION))
                    .sortBy("popularity.desc").build();
        }

        // 1) 题材（TMDB 19 / 16 位图 → 官方 genre id，多选 AND 用逗号）；
        //    动画位按 TmdbGenreZh 定位（电影 bit2 / 剧集 bit1，均映射 TMDB 16），单独处理并从普通映射移除，避免重复
        int genreChannel = movie ? 0 : 1;
        int animationBit = TmdbGenreZh.indexOf(genreChannel, "动画");
        boolean animationSelected = animationBit >= 0 && (s.pinGenreMask & (1 << animationBit)) != 0;
        int animationMode = animationSelected ? 1 : 0;
        List<Integer> genreIds = TmdbGenreZh.ids(genreChannel, s.pinGenreMask);
        genreIds.remove(Integer.valueOf(DiscoverParser.GENRE_ANIMATION));

        int channelMask = movie ? LocalFilterQuery.CH_MOVIE : LocalFilterBuilder.channelOfTypeRow(s);
        if (!movie && channelMask == (LocalFilterQuery.CH_SERIES | LocalFilterQuery.CH_ANIME)) {
            // 电视剧频道排除综艺题材（10764/10767/10763）；先剔除用户勾选的冲突题材，
            // 避免 with_genres 与 without_genres 同时包含同一 id 导致必然空结果
            genreIds.removeAll(VARIETY_GENRES);
        }
        if (!genreIds.isEmpty()) b.withGenres(genreIds);

        // 2) 频道（仅电视分类有「类型」行）；未勾选动画时默认排除 16（纯竖线 OR NOT）
        List<Integer> withoutGenres = new ArrayList<>();
        if (animationMode == 0) withoutGenres.add(DiscoverParser.GENRE_ANIMATION);
        if (!movie) {
            if (channelMask == LocalFilterQuery.CH_VARIETY) {
                if (genreIds.isEmpty() && animationMode == 0) {
                    // 仅综艺频道、未勾动画、无其它题材：with_genres 纯竖线 OR（10764|10767|10763）
                    b.withGenresOr(VARIETY_GENRES);
                } else {
                    // 综艺频道 + 题材多选或勾选动画：服务端走 with_genres AND，客户端校验综艺归属；
                    // 避免 withGenresOr(竖线) 与 withGenresAnd(逗号) 混用导致 TMDB 解析错
                    b.varietyChannel(true);
                }
            } else if (channelMask == (LocalFilterQuery.CH_SERIES | LocalFilterQuery.CH_ANIME)) {
                withoutGenres.addAll(VARIETY_GENRES);
                b.excludeVariety(true);
            }
            // CH_TV_ALL：不约束
        }

        // 3) 动画位单独处理：未勾选 → without_genres OR NOT 16；已勾选 → with_genres AND 16
        b.animationMode(animationMode);
        if (animationMode == 1) b.withGenresAnd(DiscoverParser.GENRE_ANIMATION);
        if (!withoutGenres.isEmpty()) b.withoutGenres(withoutGenres);

        // 4) 地区 → with_origin_country 粗筛 + 客户端 origin_country 精确校验（国外/其它走客户端逐条过滤）
        MovieSort.SortFilter areaRow = LocalCategory.findArea(s);
        if (areaRow != null) {
            FilterMaps.CountrySel sel = LocalFilterBuilder.countryOfRow(s, areaRow);
            if (sel.impossible) {
                b.impossible(true);
            } else if (sel.excludeCn) {
                b.excludeCn(true);
            } else if (sel.other) {
                // M6：「其它」不传 with_origin_country，客户端按 31 国白名单剔除已知国家
                b.onlyOtherCountry(true);
            } else if (!sel.empty && sel.mask != 0) {
                List<String> codes = countryCodes(sel.mask);
                if (!codes.isEmpty()) {
                    b.withOriginCountry(codes);
                    b.requiredOriginCountry(codes);
                }
            }
        }

        // 5) 排序
        MovieSort.SortFilter sortRow = LocalCategory.findSort(s);
        if (sortRow != null) {
            String value = LocalFilterBuilder.valueOf(s, sortRow);
            String label = LocalFilterBuilder.labelOf(sortRow, value);
            b.sortBy(sortBy(FilterMaps.sortOf(label, value), movie));
        }

        // 6) 年代
        MovieSort.SortFilter yearRow = LocalCategory.findYear(s);
        if (yearRow != null) {
            FilterMaps.YearSel ys = LocalFilterBuilder.yearOfRow(s, yearRow);
            if (ys.impossible) {
                b.impossible(true);
            } else if (!ys.empty) {
                b.date(dateGte(ys.min), dateLte(ys.max));
            }
        }

        // 7) 评分（多桶并集外框 + 客户端左闭右开桶谓词；不加 vote_count 门槛）
        // M4：TMDB vote_average 保留 1 位小数，上界用 .999 避免 7.0/8.0/9.0 边界漏片
        int scoreMask = s.pinScoreMask;
        if (scoreMask != 0) {
            b.scoreBuckets(scoreMask);
            String gte = "";
            String lte = "";
            boolean openTop = false;
            for (int bit = 0; bit < 4; bit++) {
                if ((scoreMask & (1 << bit)) == 0) continue;
                String bucketGte = String.valueOf(6 + bit);
                if (gte.isEmpty() || bucketGte.compareTo(gte) < 0) gte = bucketGte;
                if (bit == 3) {
                    openTop = true; // 9 以上仅 gte=9，不加 lte
                } else {
                    String bucketLte = bucketGte + ".999";
                    if (lte.isEmpty() || bucketLte.compareTo(lte) > 0) lte = bucketLte;
                }
            }
            if (!gte.isEmpty()) b.vote(gte, openTop ? "" : lte);
        }

        return b.build();
    }

    private static String sortBy(int sort, boolean movie) {
        switch (sort) {
            case FilterMaps.SORT_YEAR:
                return movie ? "primary_release_date.desc" : "first_air_date.desc";
            case FilterMaps.SORT_SCORE:
                return "vote_average.desc";
            case FilterMaps.SORT_HOT:
            default:
                return "popularity.desc";
        }
    }

    private static String dateGte(int min) {
        return min >= 0 ? String.format(Locale.ROOT, "%04d-01-01", min) : "";
    }

    private static String dateLte(int max) {
        return max >= 0 ? String.format(Locale.ROOT, "%04d-12-31", max) : "";
    }

    /** 国家位图 → TMDB ISO 代码列表（| OR）；「其它」无 ISO 映射，留空避免漏片。 */
    private static List<String> countryCodes(int mask) {
        List<String> out = new ArrayList<>();
        if (mask == FilterMaps.MASK_CNY) {
            out.add("CN");
            out.add("HK");
            out.add("TW");
            return out;
        }
        if (mask == FilterMaps.MASK_OUAMEI) {
            String[] ouamei = {"US", "GB", "FR", "DE", "IT", "ES", "CA", "AU", "IE", "SE",
                    "DK", "NL", "BE", "AT", "CH", "PT", "NZ", "PL", "MX"};
            return Arrays.asList(ouamei);
        }
        for (int i = 0; i < FilterMaps.COUNTRY_CODES.length; i++) {
            String code = FilterMaps.COUNTRY_CODES[i];
            if (TextUtils.isEmpty(code) || "OTHER".equals(code)) continue;
            if ((mask & (1 << i)) != 0) out.add(code);
        }
        return out;
    }
}
