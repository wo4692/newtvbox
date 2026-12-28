package com.github.tvbox.osc.pin.discover;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.pin.local.FilterMaps;
import com.github.tvbox.osc.pin.local.LocalCategory;
import com.github.tvbox.osc.pin.local.LocalFilterBuilder;
import com.github.tvbox.osc.pin.local.LocalFilterQuery;
import com.github.tvbox.osc.pin.local.TmdbGenreZh;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * 筛选面板状态 → TMDB discover {@link DiscoverQuery}：复用 {@code LocalCategory} / {@code FilterMaps} /
 * {@code LocalFilterBuilder} / {@code TmdbGenreZh} 的既有解析口径，不读取本地库 genres_mask / country_mask。
 *
 * <p>v3.1.20：
 * <ul>
 *   <li><b>未上映/未播出屏蔽</b>：日期上限一律卡到「今天」（Asia/Shanghai）：电影
 *       {@code primary_release_date.lte}、剧集 {@code first_air_date.lte}；与用户所选年代上限取更早者。</li>
 *   <li><b>冷门低票高分剔除</b>：按 {@code vote_count.gte} 动态门槛（见 {@link #computeVoteThreshold}），
 *       首屏服务端无结果时降一档重查一次（由游标记录生效门槛并沿用至后续页）。</li>
 * </ul>
 */
public final class DiscoverFilterBuilder {

    /** 电视剧频道剔除综艺 / 脱口秀 / 新闻（TMDB without_genres 竖线 OR NOT + 客户端兜底）。 */
    private static final List<Integer> VARIETY_GENRES =
            Arrays.asList(10764, 10767, 10763);

    // ---------------- v3.1.20 票数门槛（对齐《筛选算法2.txt》computeVoteThreshold） ----------------

    private static final int MOVIE_VOTE_BASE = 300;
    private static final int TV_VOTE_BASE = 100;
    private static final int MOVIE_VOTE_FLOOR = 80;
    private static final int TV_VOTE_FLOOR = 25;
    /** 排序系数：高分优先（或勾选 9 分以上桶时按高分口径）提高门槛；其它排序放宽。 */
    private static final double SORT_FACTOR_SCORE = 1.3d;
    private static final double SORT_FACTOR_DEFAULT = 0.5d;
    /** 地区系数：全部为低票地区 / 其它指定地区 / 不限。 */
    private static final double REGION_FACTOR_LOW = 0.45d;
    private static final double REGION_FACTOR_MIXED = 0.75d;
    /** 多题材交叉（≥2 个）时略放宽，避免空结果。 */
    private static final double COMBO_FACTOR = 0.75d;
    /** 首屏降级档位。 */
    private static final double TIER_STRICT = 1.0d;
    private static final double TIER_EMERGENCY = 0.25d;

    /** 投票基数通常低于英语主流院线的地区（对应算法参考 LOW_VOTE_REGIONS）。 */
    private static final Set<String> LOW_VOTE_REGIONS = new HashSet<>(Arrays.asList(
            "CN", "HK", "TW", "KR", "JP", "FR", "DE", "IT", "ES", "IN", "TH"));

    private DiscoverFilterBuilder() {
    }

    public static DiscoverQuery build(MovieSort.SortData s, int pinCat) {
        return build(s, pinCat, todayShanghai());
    }

    /** 可注入基准日（yyyy-MM-dd）的重载，便于单测固定「今天」。 */
    public static DiscoverQuery build(MovieSort.SortData s, int pinCat, String asOfDate) {
        boolean movie = pinCat != LocalCategory.TV;
        String today = TextUtils.isEmpty(asOfDate) ? todayShanghai() : asOfDate.trim();
        DiscoverQuery.Builder b = new DiscoverQuery.Builder().movie(movie).asOfDate(today);

        if (s == null) {
            // 默认动画模式 0（不显示动画片）：服务端下发 without_genres=16，与客户端 animationMode=0 校验同口径；
            // 频道为 CH_MOVIE / CH_TV_ALL，不需要额外剔除综艺
            int strict = computeVoteThreshold(movie, SORT_FACTOR_DEFAULT, 1.0d, 0, TIER_STRICT);
            int emergency = computeVoteThreshold(movie, SORT_FACTOR_DEFAULT, 1.0d, 0, TIER_EMERGENCY);
            return b.withoutGenres(Collections.singletonList(DiscoverParser.GENRE_ANIMATION))
                    .sortBy("popularity.desc").date("", today)
                    .voteCount(strict, emergency).build();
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
        FilterMaps.CountrySel countrySel = null;
        MovieSort.SortFilter areaRow = LocalCategory.findArea(s);
        if (areaRow != null) {
            FilterMaps.CountrySel sel = LocalFilterBuilder.countryOfRow(s, areaRow);
            countrySel = sel;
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
        int sort = FilterMaps.SORT_HOT;
        MovieSort.SortFilter sortRow = LocalCategory.findSort(s);
        if (sortRow != null) {
            String value = LocalFilterBuilder.valueOf(s, sortRow);
            String label = LocalFilterBuilder.labelOf(sortRow, value);
            sort = FilterMaps.sortOf(label, value);
        }
        b.sortBy(sortBy(sort, movie));

        // 5.1) 票数门槛（v3.1.20）：剔除 1 票 10 分等冷门高分；9 分以上桶按高分口径提门槛
        int scoreMask = s.pinScoreMask;
        boolean highScoreContext = sort == FilterMaps.SORT_SCORE || (scoreMask & (1 << 3)) != 0;
        double sortFactor = highScoreContext ? SORT_FACTOR_SCORE : SORT_FACTOR_DEFAULT;
        int genreCount = genreIds.size() + (animationMode == 1 ? 1 : 0);
        double regionFactor = regionFactorOf(countrySel, areaRow);
        int strictVoteCount = computeVoteThreshold(movie, sortFactor, regionFactor, genreCount, TIER_STRICT);
        int emergencyVoteCount = computeVoteThreshold(movie, sortFactor, regionFactor, genreCount, TIER_EMERGENCY);
        b.voteCount(strictVoteCount, emergencyVoteCount);

        // 6) 年代 + 日期上限卡到今天（v3.1.20）
        //    电影 primary_release_date.lte / 剧集 first_air_date.lte：屏蔽尚未上映/尚未播出的条目；
        //    与用户所选年代上限取更早者；日上限按 Asia/Shanghai 计算，避免 UTC 跨天误杀当天上映。
        String gte = "";
        String lte = "";
        MovieSort.SortFilter yearRow = LocalCategory.findYear(s);
        if (yearRow != null) {
            FilterMaps.YearSel ys = LocalFilterBuilder.yearOfRow(s, yearRow);
            if (ys.impossible) {
                b.impossible(true);
            } else if (!ys.empty) {
                gte = dateGte(ys.min);
                lte = dateLte(ys.max);
            }
        }
        if (lte.isEmpty() || lte.compareTo(today) > 0) lte = today;
        b.date(gte, lte);

        // 7) 评分（多桶并集外框 + 客户端左闭右开桶谓词；票数门槛见 5.1）
        // M4：TMDB vote_average 保留 1 位小数，上界用 .999 避免 7.0/8.0/9.0 边界漏片
        if (scoreMask != 0) {
            b.scoreBuckets(scoreMask);
            String gteScore = "";
            String lteScore = "";
            boolean openTop = false;
            for (int bit = 0; bit < 4; bit++) {
                if ((scoreMask & (1 << bit)) == 0) continue;
                String bucketGte = String.valueOf(6 + bit);
                if (gteScore.isEmpty() || bucketGte.compareTo(gteScore) < 0) gteScore = bucketGte;
                if (bit == 3) {
                    openTop = true; // 9 以上仅 gte=9，不加 lte
                } else {
                    String bucketLte = bucketGte + ".999";
                    if (lteScore.isEmpty() || bucketLte.compareTo(lteScore) > 0) lteScore = bucketLte;
                }
            }
            if (!gteScore.isEmpty()) b.vote(gteScore, openTop ? "" : lteScore);
        }

        return b.build();
    }

    /** 基准日：Asia/Shanghai 的今天（yyyy-MM-dd），避免服务端 UTC 跨天误杀当天上映条目。 */
    public static String todayShanghai() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date());
    }

    /**
     * 票数门槛（对齐算法参考 computeVoteThreshold）：
     * {@code max(floor, round(base × 排序系数 × 地区系数 × 多题材系数 × 档位系数))}。
     */
    static int computeVoteThreshold(boolean movie, double sortFactor, double regionFactor,
                                    int genreCount, double tierFactor) {
        int base = movie ? MOVIE_VOTE_BASE : TV_VOTE_BASE;
        int floor = movie ? MOVIE_VOTE_FLOOR : TV_VOTE_FLOOR;
        double raw = base * sortFactor * regionFactor * (genreCount >= 2 ? COMBO_FACTOR : 1.0d) * tierFactor;
        int v = (int) Math.round(raw);
        return Math.max(floor, v);
    }

    /**
     * 地区系数：不限/无法识别 → 1.0；全部选中地区属于低票地区（或「其它」）→ 0.45；
     * 其它指定地区（含欧美/国外等混合）→ 0.75。
     */
    private static double regionFactorOf(FilterMaps.CountrySel sel, MovieSort.SortFilter areaRow) {
        if (areaRow == null || sel == null || sel.empty || sel.impossible) return 1.0d;
        if (sel.other) return REGION_FACTOR_LOW;
        if (sel.excludeCn) return REGION_FACTOR_MIXED;
        if (sel.mask == 0) return 1.0d;
        boolean any = false;
        boolean allLow = true;
        for (int i = 0; i < FilterMaps.COUNTRY_CODES.length; i++) {
            if ((sel.mask & (1 << i)) == 0) continue;
            String code = FilterMaps.COUNTRY_CODES[i];
            if (TextUtils.isEmpty(code) || "OTHER".equals(code)) continue;
            any = true;
            if (!LOW_VOTE_REGIONS.contains(code)) allLow = false;
        }
        if (!any) return 1.0d;
        return allLow ? REGION_FACTOR_LOW : REGION_FACTOR_MIXED;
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
