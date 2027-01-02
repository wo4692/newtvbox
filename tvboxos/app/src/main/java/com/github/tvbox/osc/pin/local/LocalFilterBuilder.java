package com.github.tvbox.osc.pin.local;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.MovieSort;

import java.util.List;
import java.util.Map;

/**
 * {@code MovieSort.SortData} → {@link LocalFilterQuery}。
 *
 * <p>电影：channelMask=电影；题材=TMDB 19 位多选 AND；地区/排序/年代单选；评分多选并集。
 * 电视：channelMask 由原「类型」行（电视剧/综艺/不限）决定；题材=TMDB 16 位；平台行忽略。</p>
 *
 * <p>取值解析约定（v3.1.1 审查 M2）：spider 的 {@code filter.values} 是「文案(label) → 取值(value)」，
 * 而 {@code filterSelect} 里保存的是 value；不同源（如 fix瓜子 豆瓣.js）的 value 可能是
 * {@code T/R/S} 之类的编码。因此 类型 / 地区 / 年代 / 排序 一律 **文案优先、value 兜底**：
 * 先拿选中值反查文案再解析，解析不出（或者根本识别不了）才用原始 value 解析；
 * 两者都识别不了才算「未知选项」—— 地区/年代置 {@code impossible}（空页），类型退回三频道。</p>
 */
public final class LocalFilterBuilder {

    /** 自定义起止年份筛选键（与年代档位 {@code filterMultiSelect[yearRow.key]} 互斥）。 */
    public static final String YEAR_CUSTOM_START = "yearCustomStart";
    public static final String YEAR_CUSTOM_END = "yearCustomEnd";

    private LocalFilterBuilder() {
    }

    public static LocalFilterQuery build(MovieSort.SortData s, int pinCat, int page) {
        LocalFilterQuery q = new LocalFilterQuery();
        int pageNo = page < 1 ? 1 : page;
        q.limit = LocalFilterQuery.PAGE_LIMIT;
        q.offset = (pageNo - 1) * LocalFilterQuery.PAGE_LIMIT;

        if (s == null) {
            q.channelMask = pinCat == LocalCategory.TV ? LocalFilterQuery.CH_TV_ALL : LocalFilterQuery.CH_MOVIE;
            return q;
        }

        // 1) 频道 / 类型（文案优先、value 兜底）
        if (pinCat == LocalCategory.TV) {
            q.channelMask = channelOfTypeRow(s);
            q.genreMask = s.pinGenreMask;
        } else {
            q.channelMask = LocalFilterQuery.CH_MOVIE;
            q.genreMask = s.pinGenreMask;
        }
        q.genreAnd = true;
        q.scoreMask = s.pinScoreMask;

        // 2) 地区（文案优先、value 兜底）
        MovieSort.SortFilter areaRow = LocalCategory.findArea(s);
        if (areaRow != null) {
            FilterMaps.CountrySel sel = countryOfRow(s, areaRow);
            if (sel.impossible) {
                q.impossible = true;
            } else if (sel.excludeCn) {
                q.countryExclude = true;
            } else if (!sel.empty && sel.mask != 0) {
                q.countryMask = sel.mask;
            }
        }

        // 3) 排序（文案优先、value 兜底；T/R/S 等编码仍可用）
        MovieSort.SortFilter sortRow = LocalCategory.findSort(s);
        if (sortRow != null) {
            String value = valueOf(s, sortRow);
            String label = labelOf(sortRow, value);
            q.sort = FilterMaps.sortOf(label, value);
        }

        // 4) 年代（文案优先、value 兜底）
        MovieSort.SortFilter yearRow = LocalCategory.findYear(s);
        if (yearRow != null) {
            FilterMaps.YearSel ys = yearOfRow(s, yearRow);
            if (ys.impossible) {
                q.impossible = true;
            } else if (!ys.empty) {
                q.yearMin = ys.min;
                q.yearMax = ys.max;
            }
        }

        // 5) 平台：原行保留但不参与查询
        return q;
    }

    // ---------------- 类型行 ----------------

    /** 电视「类型」行 → channelMask：文案优先，value 兜底；都识别不了/不限 → 三频道。 */
    public static int channelOfTypeRow(MovieSort.SortData s) {
        MovieSort.SortFilter row = LocalCategory.findType(s);
        if (row == null) return LocalFilterQuery.CH_TV_ALL;
        String value = valueOf(s, row);
        String label = labelOf(row, value);
        if (!TextUtils.isEmpty(label)) {
            if (FilterMaps.isAllLabel(label)) return LocalFilterQuery.CH_TV_ALL;
            int byLabel = channelOfText(label);
            if (byLabel > 0) return byLabel;
        }
        if (!TextUtils.isEmpty(value)) {
            if (FilterMaps.isAllLabel(value)) return LocalFilterQuery.CH_TV_ALL;
            int byValue = channelOfText(value);
            if (byValue > 0) return byValue;
        }
        return LocalFilterQuery.CH_TV_ALL;
    }

    /** 文案/取值 → 频道位；识别不出返回 0。 */
    private static int channelOfText(String text) {
        if (TextUtils.isEmpty(text)) return 0;
        if (text.contains("综艺")) return LocalFilterQuery.CH_VARIETY;
        if (text.contains("电视") || text.contains("剧")) {
            return LocalFilterQuery.CH_SERIES | LocalFilterQuery.CH_ANIME;
        }
        return 0;
    }

    // ---------------- 地区 / 年代 ----------------

    /** 地区行 → CountrySel：文案优先，文案解析不了（或识别不出）再用 value 兜底。 */
    public static FilterMaps.CountrySel countryOfRow(MovieSort.SortData s, MovieSort.SortFilter row) {
        String value = valueOf(s, row);
        String label = labelOf(row, value);
        FilterMaps.CountrySel sel = null;
        if (!TextUtils.isEmpty(label)) {
            if (FilterMaps.isAllLabel(label)) return FilterMaps.country("");
            sel = FilterMaps.country(label);
            if (!sel.impossible) return sel;
        }
        if (!TextUtils.isEmpty(value) && !value.equals(label)) {
            FilterMaps.CountrySel byValue = FilterMaps.country(value);
            if (!byValue.impossible) return byValue;
            if (sel == null) sel = byValue;
        }
        return sel != null ? sel : FilterMaps.country("");
    }

    /**
     * v3.1.21：年代行 → YearSel（支持 1~2 项区间）。
     * 优先读 {@code filterMultiSelect[row.key]}（点击序，≤2 个 value）；
     * 空时兼容旧单选 {@code filterSelect[row.key]}；每项「文案优先、value 兜底」后交给 {@link FilterMaps#yearRange}。
     */
    public static FilterMaps.YearSel yearOfRow(MovieSort.SortData s, MovieSort.SortFilter row) {
        if (s == null || row == null || row.key == null) return FilterMaps.year("");
        // 自定义起止年份优先（自有库与站源共用本入口）；任一非空即走自定义区间，原档位路径完全不变
        String customStart = s.filterSelect == null ? "" : s.filterSelect.get(YEAR_CUSTOM_START);
        String customEnd = s.filterSelect == null ? "" : s.filterSelect.get(YEAR_CUSTOM_END);
        if ((!TextUtils.isEmpty(customStart) && !FilterMaps.isAllLabel(customStart))
                || (!TextUtils.isEmpty(customEnd) && !FilterMaps.isAllLabel(customEnd))) {
            return FilterMaps.yearCustom(customStart, customEnd);
        }
        List<String> selected = null;
        if (s.filterMultiSelect != null) selected = s.filterMultiSelect.get(row.key);
        if (selected == null || selected.isEmpty()) {
            String legacy = valueOf(s, row);
            if (TextUtils.isEmpty(legacy) || FilterMaps.isAllLabel(legacy)) return FilterMaps.year("");
            selected = java.util.Collections.singletonList(legacy);
        }
        List<String> texts = new java.util.ArrayList<String>();
        for (String v : selected) {
            String val = v == null ? "" : v.trim();
            if (val.isEmpty() || FilterMaps.isAllLabel(val)) continue;
            String label = labelOf(row, val);
            texts.add(TextUtils.isEmpty(label) ? val : label);
        }
        return FilterMaps.yearRange(texts);
    }

    // ---------------- 工具 ----------------

    /** filterSelect 中该行选中的原始值。 */
    public static String valueOf(MovieSort.SortData s, MovieSort.SortFilter row) {
        if (s == null || s.filterSelect == null || row == null || row.key == null) return "";
        String v = s.filterSelect.get(row.key);
        return v == null ? "" : v;
    }

    /** 选中值对应的显示文案（找不到返回空串）。filter.values 是「文案 → 取值」。 */
    public static String labelOf(MovieSort.SortFilter row, String value) {
        if (row == null || row.values == null || value == null) return "";
        for (Map.Entry<String, String> e : row.values.entrySet()) {
            String v = e.getValue() == null ? "" : e.getValue();
            if (v.equals(value)) {
                String k = e.getKey();
                return k == null ? "" : k;
            }
        }
        return "";
    }
}
