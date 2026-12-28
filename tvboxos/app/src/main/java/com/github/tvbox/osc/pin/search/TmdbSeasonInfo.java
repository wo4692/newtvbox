package com.github.tvbox.osc.pin.search;

/**
 * v3.1.19 TMDB 季详情（{@code /tv/{id}/season/{n}}）解析结果。
 *
 * <p>只关心带季片名搜索需要的字段：季名（用于拼带季标题）、季海报、季简介、季播出年、集数。
 * {@link #valid} 为 false 表示「该季不存在 / 该季为空」（无集数且无播出日期），
 * 调用方必须<b>丢弃</b>该条目，不能退化成节目级条目冒充（交付总监裁决）。</p>
 */
public final class TmdbSeasonInfo {

    /** 季号（1 起）。 */
    public int season;
    /** TMDB 季名（zh-CN 多为「第 4 季」）。 */
    public String name = "";
    /** 季海报 path（不含图片前缀）。 */
    public String posterPath = "";
    /** 季简介（zh-CN）。 */
    public String overview = "";
    /** 季播出年（air_date 前 4 位，缺失为 0）。 */
    public int airYear;
    /** 集数（episodes 长度 / episode_count 取大者）。 */
    public int episodeCount;
    /** 该季是否有效（存在且有集数或播出日期）。 */
    public boolean valid;
}
