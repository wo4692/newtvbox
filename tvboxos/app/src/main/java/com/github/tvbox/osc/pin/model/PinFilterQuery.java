package com.github.tvbox.osc.pin.model;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code POST /v1/filter/query} 请求体装配。
 *
 * <p>硬约束：电影题材是中文名字符串数组，剧集/综艺/动画是数字题材 ID 数组，二者<b>绝不能混用</b>；
 * {@code genre_mode} 恒为 {@code "and"}（多选交集）；{@code score_min} 为 0 时不传、
 * 剧集类不小于 6、任何情况都不 +0.1。</p>
 */
public final class PinFilterQuery {

    /** 空串表示电影（后端「省略＝电影」）。 */
    public String channel = "";
    public List<PinGenreOption> genres = new ArrayList<>();
    public int scoreMin = 0;
    public String sort = "";
    public int offset = 0;
    public int limit = PinConfig.PAGE_LIMIT;
    public String lang = "zh";

    public boolean isMovie() {
        return PinConfig.isMovieChannel(channel);
    }

    public void setChannel(String channel) {
        this.channel = PinConfig.CH_MOVIE.equals(channel) ? "" : (channel == null ? "" : channel);
    }

    public String channelOrDefault() {
        return TextUtils.isEmpty(channel) ? PinConfig.CH_MOVIE : channel;
    }

    public String effectiveSort() {
        return PinConfig.normalizeSort(channelOrDefault(), sort);
    }

    public int effectiveScoreMin() {
        return PinConfig.scoreMinFor(channelOrDefault(), scoreMin);
    }

    public JSONObject toJson() {
        JSONObject body = new JSONObject();
        try {
            if (!TextUtils.isEmpty(channel)) body.put("channel", channel);
            JSONArray genreArray = new JSONArray();
            if (genres != null) {
                for (PinGenreOption o : genres) {
                    if (o == null) continue;
                    if (isMovie()) {
                        // 电影：中文题材名（审查 Q11：统一用 display()，id≠name 时也不发错值）
                        String name = o.display();
                        if (!TextUtils.isEmpty(name)) genreArray.put(name);
                    } else {
                        // 剧集/综艺/动画：数字题材 ID
                        long id = o.numericId();
                        if (id > 0) genreArray.put(id);
                    }
                }
            }
            if (genreArray.length() > 0) {
                body.put("genres", genreArray);
                body.put("genre_mode", "and");
            }
            int sm = effectiveScoreMin();
            if (sm > 0) body.put("score_min", sm);
            body.put("sort", effectiveSort());
            body.put("offset", Math.max(0, offset));
            body.put("limit", limit <= 0 ? PinConfig.PAGE_LIMIT : limit);
        } catch (JSONException ignored) {
        }
        return body;
    }
}
