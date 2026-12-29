package com.github.tvbox.osc.pin.tmdb;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * v3.1.21：TMDB {@code origin_country} ISO 国家代码 → 中文地区名（纯 Java 工具类）。
 * <p>港澳台统一带「中国」前缀；未收录代码原样返回大写代码，不丢信息。</p>
 */
public final class TmdbCountryZh {

    private static final Map<String, String> CODE_ZH = new HashMap<String, String>();

    static {
        CODE_ZH.put("CN", "中国");
        CODE_ZH.put("HK", "中国香港");
        CODE_ZH.put("TW", "中国台湾");
        CODE_ZH.put("MO", "中国澳门");
        CODE_ZH.put("US", "美国");
        CODE_ZH.put("KR", "韩国");
        CODE_ZH.put("JP", "日本");
        CODE_ZH.put("GB", "英国");
        CODE_ZH.put("UK", "英国");
        CODE_ZH.put("FR", "法国");
        CODE_ZH.put("DE", "德国");
        CODE_ZH.put("IT", "意大利");
        CODE_ZH.put("ES", "西班牙");
        CODE_ZH.put("IN", "印度");
        CODE_ZH.put("TH", "泰国");
        CODE_ZH.put("RU", "俄罗斯");
        CODE_ZH.put("CA", "加拿大");
        CODE_ZH.put("AU", "澳大利亚");
        CODE_ZH.put("IE", "爱尔兰");
        CODE_ZH.put("SE", "瑞典");
        CODE_ZH.put("BR", "巴西");
        CODE_ZH.put("DK", "丹麦");
        CODE_ZH.put("PH", "菲律宾");
        CODE_ZH.put("SG", "新加坡");
        CODE_ZH.put("MY", "马来西亚");
        CODE_ZH.put("NL", "荷兰");
        CODE_ZH.put("BE", "比利时");
        CODE_ZH.put("AT", "奥地利");
        CODE_ZH.put("CH", "瑞士");
        CODE_ZH.put("PT", "葡萄牙");
        CODE_ZH.put("NZ", "新西兰");
        CODE_ZH.put("PL", "波兰");
        CODE_ZH.put("MX", "墨西哥");
        // 其它 TMDB 常见原产国
        CODE_ZH.put("NO", "挪威");
        CODE_ZH.put("FI", "芬兰");
        CODE_ZH.put("CZ", "捷克");
        CODE_ZH.put("HU", "匈牙利");
        CODE_ZH.put("GR", "希腊");
        CODE_ZH.put("TR", "土耳其");
        CODE_ZH.put("AR", "阿根廷");
        CODE_ZH.put("CL", "智利");
        CODE_ZH.put("CO", "哥伦比亚");
        CODE_ZH.put("ZA", "南非");
        CODE_ZH.put("EG", "埃及");
        CODE_ZH.put("IL", "以色列");
        CODE_ZH.put("UA", "乌克兰");
        CODE_ZH.put("ID", "印度尼西亚");
        CODE_ZH.put("VN", "越南");
        CODE_ZH.put("PK", "巴基斯坦");
        CODE_ZH.put("IS", "冰岛");
        CODE_ZH.put("LU", "卢森堡");
        CODE_ZH.put("RO", "罗马尼亚");
        CODE_ZH.put("BG", "保加利亚");
        CODE_ZH.put("HR", "克罗地亚");
        CODE_ZH.put("RS", "塞尔维亚");
        CODE_ZH.put("SK", "斯洛伐克");
        CODE_ZH.put("SI", "斯洛文尼亚");
        CODE_ZH.put("EE", "爱沙尼亚");
        CODE_ZH.put("LV", "拉脱维亚");
        CODE_ZH.put("LT", "立陶宛");
        CODE_ZH.put("CU", "古巴");
        CODE_ZH.put("PR", "波多黎各");
        CODE_ZH.put("PE", "秘鲁");
        CODE_ZH.put("VE", "委内瑞拉");
        CODE_ZH.put("UY", "乌拉圭");
        CODE_ZH.put("EC", "厄瓜多尔");
        CODE_ZH.put("MA", "摩洛哥");
        CODE_ZH.put("NG", "尼日利亚");
        CODE_ZH.put("SA", "沙特阿拉伯");
        CODE_ZH.put("AE", "阿联酋");
    }

    private TmdbCountryZh() {
    }

    public static String codeToZh(String code) {
        if (code == null) return "";
        String upper = code.trim().toUpperCase(Locale.ROOT);
        if (upper.isEmpty()) return "";
        String zh = CODE_ZH.get(upper);
        return zh == null ? upper : zh;
    }

    /** 批量转换并去重（保留原顺序）。 */
    public static List<String> toZhList(List<String> codes) {
        List<String> out = new ArrayList<String>();
        if (codes == null) return out;
        for (String c : codes) {
            String zh = codeToZh(c);
            if (!zh.isEmpty() && !out.contains(zh)) out.add(zh);
        }
        return out;
    }
}
