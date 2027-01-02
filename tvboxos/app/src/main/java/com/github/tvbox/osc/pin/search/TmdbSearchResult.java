package com.github.tvbox.osc.pin.search;

import com.github.tvbox.osc.pin.person.TmdbPerson;

import java.util.ArrayList;
import java.util.List;

/**
 * v3.1.4 TMDB 直搜结果（单次 {@code /search/multi} 的解析产物）。
 * <ul>
 *   <li>{@link #persons}：已过滤无关模糊命中、同 id 去重、有头像优先 + popularity 降序
 *       （同名不同 id 仅保留一条：有头像 / 信息完整 / popularity 优先，含别名兜底）；</li>
 *   <li>{@link #movies}/{@link #tvs}：按 media_type 分组（供 header 统计）；</li>
 *   <li>{@link #videos}：按 TMDB 返回顺序合并的影视列表（按 media_type+id 去重，网格展示用）。</li>
 * </ul>
 */
public final class TmdbSearchResult {

    public String query = "";
    public List<TmdbPerson.Item> persons = new ArrayList<>();
    public List<TmdbVideoItem> movies = new ArrayList<>();
    public List<TmdbVideoItem> tvs = new ArrayList<>();
    /** 网格展示顺序：保持 TMDB 返回顺序的 movie+tv 合并列表（已按 media_type+id 去重）。 */
    public List<TmdbVideoItem> videos = new ArrayList<>();
    /**
     * v3.1.18：本次结果是否来自「带季查询 → 基名回退」第二阶段（{@code /search/multi(基名)}）。
     * 供直达判定/诊断使用：基名回退时无季条目只保留 tv。
     */
    public boolean usedBaseFallback = false;

    public boolean isEmpty() {
        return (persons == null || persons.isEmpty())
                && (videos == null || videos.isEmpty());
    }

    public int personCount() {
        return persons == null ? 0 : persons.size();
    }

    public int videoCount() {
        return videos == null ? 0 : videos.size();
    }
}
