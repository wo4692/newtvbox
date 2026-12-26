package com.tvbox.newtvbox;

import java.net.URLEncoder;
import java.util.List;

/** 可选：直连标准苹果 CMS VOD JSON 接口（?ac=detail&wd= 或 ?ac=list）。 */
public final class VodApiClient {
    private VodApiClient() {}

    public static List<MediaItem> search(String baseUrl, String keyword) throws Exception {
        String sep = baseUrl.contains("?") ? "&" : "?";
        String url = baseUrl + sep + "ac=detail&wd=" + URLEncoder.encode(keyword, "UTF-8") + "&pg=1";
        return Catalog.parse(ConfigLoader.httpGet(url));
    }

    public static List<MediaItem> list(String baseUrl, int page) throws Exception {
        String sep = baseUrl.contains("?") ? "&" : "?";
        String url = baseUrl + sep + "ac=list&pg=" + page;
        return Catalog.parse(ConfigLoader.httpGet(url));
    }
}
