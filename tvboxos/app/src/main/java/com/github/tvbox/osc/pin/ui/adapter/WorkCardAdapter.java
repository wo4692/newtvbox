package com.github.tvbox.osc.pin.ui.adapter;

import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.model.PinWork;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;

/**
 * 片库筛选 / 搜索结果卡片：标题、年份、片库题材、评分（电影「综合评分」douban ?? vote_avg；
 * 剧集类「TMDB 评分」vote_avg），禁用 {@code score5}。
 */
public class WorkCardAdapter extends BaseQuickAdapter<PinWork, BaseViewHolder> {

    public WorkCardAdapter() {
        super(R.layout.item_work_card, new ArrayList<PinWork>());
    }

    @Override
    protected void convert(BaseViewHolder helper, PinWork item) {
        if (item == null) return;
        helper.setText(R.id.tvName, TextUtils.isEmpty(item.title) ? item.titleOrig : item.title);
        String year = item.displayYear() > 0 ? String.valueOf(item.displayYear()) : "";
        String genre = item.genreText();
        StringBuilder sub = new StringBuilder();
        if (!TextUtils.isEmpty(year)) sub.append(year);
        if (!TextUtils.isEmpty(genre)) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(genre);
        }
        String typeLabel = item.typeLabel();
        if (!TextUtils.isEmpty(typeLabel)) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(typeLabel);
        }
        helper.setText(R.id.tvSub, sub.toString());

        String score = item.scoreText();
        boolean hasScore = !TextUtils.isEmpty(score);
        helper.setText(R.id.tvScore, hasScore ? score : "");
        helper.getView(R.id.tvScore).setVisibility(hasScore ? View.VISIBLE : View.GONE);
        helper.setText(R.id.tvScoreLabel, hasScore ? item.scoreLabel : "");
        helper.getView(R.id.tvScoreLabel).setVisibility(hasScore ? View.VISIBLE : View.GONE);

        ImageView poster = helper.getView(R.id.ivPoster);
        String label = TextUtils.isEmpty(item.title) ? item.titleOrig : item.title;
        if (!TextUtils.isEmpty(item.poster)) {
            ImgUtil.load(item.poster, poster, 0, 0, 0, label);
        } else {
            poster.setImageDrawable(ImgUtil.createTextDrawable(label));
        }
    }
}
