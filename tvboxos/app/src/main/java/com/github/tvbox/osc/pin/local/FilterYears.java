package com.github.tvbox.osc.pin.local;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 筛选年代档位生成与「当前年份」计算（纯函数，Asia/Shanghai 口径）。
 *
 * <p>档位规则：1960 年起按十年一档（标签写成明确区间，如 {@code 1990–1999}），
 * 从 {@link #START_YEAR} 起按当前年份每年一档（如 {@code 2020} … {@code 2027}），
 * 不再提供「2020年代」粗档；最早一档为「更早」。</p>
 *
 * <p>与 {@code DiscoverFilterBuilder.todayShanghai()} 共用 Asia/Shanghai 口径，
 * 避免 UTC 跨天时「选项已到本年而日期上限仍为去年」的错配。Java 8 / minSdk19 不使用 java.time。</p>
 */
public final class FilterYears {

    /** 逐年档起点（含）。 */
    public static final int START_YEAR = 2020;
    /** 自定义起止年份下界（含）。 */
    public static final int CUSTOM_MIN_YEAR = 1900;
    /** 年份上界保护。 */
    public static final int MAX_YEAR = 2100;
    public static final String ALL = "全部";
    public static final String EARLIER = "更早";

    /** 十年粗档，标签一律写成明确区间（U+2013 en dash）。 */
    private static final String[] DECADES = {
            "2010–2019", "2000–2009", "1990–1999", "1980–1989", "1970–1979", "1960–1969"
    };

    private FilterYears() {
    }

    /** 当前年份（Asia/Shanghai）。 */
    public static int currentYear() {
        return currentYear(System.currentTimeMillis());
    }

    /** 可注入时间戳的当前年份（Asia/Shanghai），便于测试。 */
    public static int currentYear(long epochMillis) {
        return currentYear(todayShanghai(epochMillis));
    }

    /** 从 {@code yyyy-MM-dd} 取年份；不可解析时回退系统当前年份。 */
    public static int currentYear(String asOfDate) {
        if (asOfDate != null && asOfDate.length() >= 4) {
            try {
                int y = Integer.parseInt(asOfDate.substring(0, 4));
                if (y >= 1900 && y <= MAX_YEAR) return y;
            } catch (Throwable ignored) {
            }
        }
        return currentYear(todayShanghai(System.currentTimeMillis()));
    }

    /** 今日日期（Asia/Shanghai，yyyy-MM-dd）。 */
    public static String todayShanghai() {
        return todayShanghai(System.currentTimeMillis());
    }

    /** 可注入时间戳的今日日期（Asia/Shanghai）。 */
    public static String todayShanghai(long epochMillis) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date(epochMillis));
    }

    /**
     * 生成年代行 {@code label -> value} 映射（默认行 label 与 value 相同，避免映射分叉）。
     * 顺序为新→旧：全部 → 当前年 … 2020（逐年）→ 2010–2019 … 1960–1969 → 更早。
     */
    public static LinkedHashMap<String, String> defaultYearValues(int currentYear) {
        LinkedHashMap<String, String> values = new LinkedHashMap<String, String>();
        values.put(ALL, "");
        int top = Math.min(MAX_YEAR, Math.max(START_YEAR, currentYear));
        for (int y = top; y >= START_YEAR; y--) {
            String s = String.valueOf(y);
            values.put(s, s);
        }
        for (int i = 0; i < DECADES.length; i++) {
            values.put(DECADES[i], DECADES[i]);
        }
        values.put(EARLIER, EARLIER);
        return values;
    }

    /**
     * 自定义起止年份候选值（label → value）：首项「不限」→ {@code ""}，其余 1900..当前年份倒序，
     * 标签与值均为四位年份字符串。不列未来年份，避免与「未上映屏蔽」冲突。
     */
    public static LinkedHashMap<String, String> customYearValues() {
        return customYearValues(currentYear());
    }

    /** 可注入当前年份的 {@link #customYearValues()}（Asia/Shanghai 口径，便于测试）。 */
    public static LinkedHashMap<String, String> customYearValues(int currentYear) {
        LinkedHashMap<String, String> values = new LinkedHashMap<String, String>();
        values.put("不限", "");
        int top = Math.min(MAX_YEAR, Math.max(CUSTOM_MIN_YEAR, currentYear));
        for (int y = top; y >= CUSTOM_MIN_YEAR; y--) {
            String s = String.valueOf(y);
            values.put(s, s);
        }
        return values;
    }
}
