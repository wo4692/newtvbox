package com.github.tvbox.osc.pin.model;

import com.github.tvbox.osc.pin.PinConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * 片库筛选页的运行时状态（频道 / 已选题材 / 评分下限 / 排序 / 分页）。
 * 切换频道必须清空已选题材 + 重置分页 + 重新拉取字典。
 */
public final class PinFilterState {

    public String channel = PinConfig.CH_MOVIE;
    public final List<PinGenreOption> selectedGenres = new ArrayList<>();
    public int scoreOption = 0;
    public int sortIndex = 0;
    public int offset = 0;
    public int total = 0;
    public boolean hasMore = false;
    public boolean loading = false;

    /**
     * 切频道：清空已选题材 + 重置分页 + 排序回默认 + 评分回「不限」
     * （审查 I3：与 phase2 说明一致；UI adapter 需同步调用 setSelectedIndex）。
     */
    public void switchChannel(String newChannel) {
        channel = PinConfig.normalizeChannel(newChannel);
        selectedGenres.clear();
        scoreOption = 0;
        offset = 0;
        total = 0;
        hasMore = false;
        sortIndex = 0;
        loading = false;
    }

    public boolean isGenreSelected(PinGenreOption option) {
        if (option == null) return false;
        for (PinGenreOption o : selectedGenres) {
            if (o == null) continue;
            if (o.numeric == option.numeric && equals(o.id, option.id)) return true;
        }
        return false;
    }

    public void toggleGenre(PinGenreOption option) {
        if (option == null) return;
        for (int i = 0; i < selectedGenres.size(); i++) {
            PinGenreOption o = selectedGenres.get(i);
            if (o != null && o.numeric == option.numeric && equals(o.id, option.id)) {
                selectedGenres.remove(i);
                return;
            }
        }
        selectedGenres.add(option);
    }

    public void clearGenres() {
        selectedGenres.clear();
    }

    public PinFilterQuery buildQuery() {
        PinFilterQuery q = new PinFilterQuery();
        q.setChannel(PinConfig.isMovieChannel(channel) ? PinConfig.CH_MOVIE : channel);
        q.genres.addAll(selectedGenres);
        q.scoreMin = PinConfig.scoreMinFor(channel, scoreOption);
        q.sort = PinConfig.sortFor(channel, sortIndex);
        q.offset = offset;
        q.limit = PinConfig.PAGE_LIMIT;
        return q;
    }

    public int scoreMin() {
        return PinConfig.scoreMinFor(channel, scoreOption);
    }

    public boolean isMovie() {
        return PinConfig.isMovieChannel(channel);
    }

    private static boolean equals(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
