package com.github.tvbox.osc.util;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.ui.activity.SearchActivity;
import com.orhanobut.hawk.Hawk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

public class SearchHelper {

    public static HashMap<String, String> getSourcesForSearch() {
        HashMap<String, String> mCheckSources;
        try {
            String api = Hawk.get(HawkConfig.API_URL, "");
            if(api.isEmpty())return null;
            HashMap<String, HashMap<String, String>> mCheckSourcesForApi = Hawk.get(HawkConfig.SOURCES_FOR_SEARCH, new HashMap<>());
            mCheckSources = mCheckSourcesForApi.get(api);
        } catch (Exception e) {
            return null;
        }
        if (mCheckSources == null || mCheckSources.isEmpty()) {
            mCheckSources = getSources();
        }
//        else {
//            HashMap<String, String> newSources = getSources();
//            for (Map.Entry<String, String> entry : newSources.entrySet()) {
//                String newKey = entry.getKey();
//                String newValue = entry.getValue();
//                if (!mCheckSources.containsKey(newKey)) {
//                    mCheckSources.put(newKey, newValue);
//                }
//            }
//            Iterator<Map.Entry<String, String>> iterator = mCheckSources.entrySet().iterator();
//            while (iterator.hasNext()) {
//                Map.Entry<String, String> oldEntry = iterator.next();
//                String oldKey = oldEntry.getKey();
//                if (!newSources.containsKey(oldKey)) {
//                    iterator.remove();
//                }
//            }
//        }
        if (mCheckSources == null) return null;
        try {
            // 收进「不常用频道」的数据源不参与搜索
            for (String hiddenKey : SourceManager.getHidden()) {
                mCheckSources.remove(hiddenKey);
            }
        } catch (Throwable ignored) {
        }
        return mCheckSources;
    }

    public static void putCheckedSources(HashMap<String, String> mCheckSources,boolean isAll) {
        String api = Hawk.get(HawkConfig.API_URL, "");
        if (api.isEmpty()) {
            return;
        }
        HashMap<String, HashMap<String, String>> mCheckSourcesForApi = Hawk.get(HawkConfig.SOURCES_FOR_SEARCH,null);

        if(isAll){
            if (mCheckSourcesForApi == null) return;
            if (mCheckSourcesForApi.containsKey(api)) mCheckSourcesForApi.remove(api);
        }else {
            if (mCheckSourcesForApi == null) mCheckSourcesForApi = new HashMap<>();
            mCheckSourcesForApi.put(api, mCheckSources);
        }
        SearchActivity.setCheckedSourcesForSearch(mCheckSources);
        Hawk.put(HawkConfig.SOURCES_FOR_SEARCH, mCheckSourcesForApi);
    }

    public static HashMap<String, String> getSources(){
        HashMap<String, String> mCheckSources = new HashMap<>();
        for (SourceBean bean : ApiConfig.get().getSourceBeanList()) {
            if (!bean.isSearchable()) {
                continue;
            }
            if (SourceManager.isHidden(bean.getKey())) {
                continue;
            }
            mCheckSources.put(bean.getKey(), "1");
        }
        return mCheckSources;
    }

    public static List<Movie.Video> sortSearchResults(List<Movie.Video> videos, String searchTitle) {
        List<Movie.Video> results = new ArrayList<>();
        if (videos != null) {
            for (Movie.Video video : videos) {
                if (video == null) continue;
                // 关键词搜索：片名包含关键词即命中（过滤解说/预告等衍生内容）；搜索目录项保留
                if ("folder".equals(video.tag) || FilterEngine.strictTitleMatch(searchTitle, video.name)) {
                    results.add(video);
                }
            }
        }
        final String keyword = normalizeSearchText(searchTitle);
        if (keyword.isEmpty() || results.size() < 2) return results;
        final HashMap<Movie.Video, Integer> scores = new HashMap<>();
        for (Movie.Video video : results) {
            String name = normalizeSearchText(video == null ? null : video.name);
            int score = name.equals(keyword) ? 3 : name.startsWith(keyword) ? 2 : name.contains(keyword) ? 1 : 0;
            scores.put(video, score);
        }
        // 稳定排序仅调整当前站点内的顺序，所有结果均保留。
        Collections.sort(results, new Comparator<Movie.Video>() {
            @Override
            public int compare(Movie.Video left, Movie.Video right) {
                return scores.get(right) - scores.get(left);
            }
        });
        return results;
    }

    private static String normalizeSearchText(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    public static List<String> splitWords(String text) {
        List<String> result = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) {
            return result;
        }
        result.add(text);
        String[] parts = text.split("\\W+");
        if (parts.length > 1) {
            result.addAll(Arrays.asList(parts));
        }
        // v3.1.18：片名带季号（第X季 / X季 / S0X / Season X）时追加基名变体（去重），
        // 顺序保持「原词 → 分词 → 基名」；不再生成「下一季」
        // （旧 SEASON_SUFFIX_PATTERN / nextSeason 逻辑已删除，详情见 SeasonTitle）。
        if (SeasonTitle.queryHasSeason(text)) {
            List<String> variants = SeasonTitle.variants(text, 2);
            for (int i = 1; i < variants.size(); i++) {
                String base = variants.get(i);
                if (base == null) continue;
                String trimmed = base.trim();
                if (!trimmed.isEmpty() && !result.contains(trimmed)) {
                    result.add(trimmed);
                }
            }
        } else {
            // v3.1.18-FIX：无季查询保持基线行为——尾随 1-2 位数字（流浪地球2 / 庆余年2）补一次基名
            // （流浪地球 / 庆余年），位置在分词之后；**不**生成「下一季」。
            // 注意这里只是取基名文本，parseCandidate 的结果不参与匹配：
            // queryHasSeason=false → strictTitleMatch 仍走原有「归一包含」逻辑。
            SeasonTitle.Parsed tail = SeasonTitle.parseCandidate(text, true);
            if (tail.hasSeason) {
                String base = tail.baseRaw != null && !tail.baseRaw.isEmpty()
                        ? tail.baseRaw : tail.baseNorm;
                if (base != null) {
                    String trimmed = base.trim();
                    if (!trimmed.isEmpty() && !result.contains(trimmed)) {
                        result.add(trimmed);
                    }
                }
            }
        }
        return result;
    }

}
