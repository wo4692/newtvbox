package com.github.tvbox.osc.pin.ui.adapter;

import android.text.TextUtils;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.pin.tmdb.TmdbSeasonBrief;

import java.util.ArrayList;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * 「查看全部季」7 列海报网格适配器：复用 {@code item_person_credit_grid.xml}，
 * 主标题「第N季」、副标题「年份 · N集」，季卡不回退节目级 backdrop（缺海报走文字占位）。
 */
public class SeasonCreditGridAdapter extends BaseQuickAdapter<TmdbSeasonBrief, BaseViewHolder> {

    public SeasonCreditGridAdapter() {
        super(R.layout.item_person_credit_grid, new ArrayList<TmdbSeasonBrief>());
    }

    @Override
    protected void convert(BaseViewHolder helper, TmdbSeasonBrief s) {
        if (s == null) return;
        String title = s.displayTitle();
        helper.setText(R.id.tvCreditGridTitle, title);
        StringBuilder sub = new StringBuilder();
        if (s.airYear > 0) sub.append(s.airYear);
        if (s.episodeCount > 0) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(s.episodeCount).append("集");
        }
        helper.setText(R.id.tvCreditGridSub, sub.toString());

        ImageView poster = helper.getView(R.id.ivCreditGridPoster);
        int w = AutoSizeUtils.mm2px(poster.getContext(), 160);
        int h = AutoSizeUtils.mm2px(poster.getContext(), 240);
        // backdropPath / sourcePic 均传空：绝不回退节目级横图造成 20 张同图
        PosterResolver.loadCard(TextUtils.isEmpty(s.posterPath) ? "" : s.posterPath,
                "", "", poster, 6, w, h, title);
    }
}
