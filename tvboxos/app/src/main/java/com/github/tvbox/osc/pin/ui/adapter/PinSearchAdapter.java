package com.github.tvbox.osc.pin.ui.adapter;

import android.text.TextUtils;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.model.PinWork;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;

/**
 * 片库搜索结果适配器（复用既有 {@code item_search} 卡片样式）。
 * 与逐站点搜索的区别：来源位显示片库频道类型，备注位显示年份 / 题材 / 评分。
 */
public class PinSearchAdapter extends BaseQuickAdapter<PinWork, BaseViewHolder> {

    public PinSearchAdapter() {
        super(R.layout.item_search, new ArrayList<PinWork>());
    }

    @Override
    protected void convert(BaseViewHolder helper, PinWork item) {
        if (item == null) return;
        String title = TextUtils.isEmpty(item.title) ? item.titleOrig : item.title;
        helper.setText(R.id.tvName, title);
        String type = item.typeLabel();
        helper.setText(R.id.tvSite, TextUtils.isEmpty(type) ? "片库" : type);

        StringBuilder note = new StringBuilder();
        if (item.displayYear() > 0) note.append(item.displayYear());
        String genre = item.genreText();
        if (!TextUtils.isEmpty(genre)) {
            if (note.length() > 0) note.append(" · ");
            note.append(genre);
        }
        String score = item.scoreText();
        if (!TextUtils.isEmpty(score)) {
            if (note.length() > 0) note.append(" · ");
            note.append(score);
            if (!TextUtils.isEmpty(item.scoreLabel)) note.append(" ").append(item.scoreLabel);
        }
        helper.setText(R.id.tvNote, note.toString());
        helper.getView(R.id.tvNote).setVisibility(note.length() == 0 ? android.view.View.GONE : android.view.View.VISIBLE);

        ImageView thumb = helper.getView(R.id.ivThumb);
        if (!TextUtils.isEmpty(item.poster)) {
            ImgUtil.load(item.poster, thumb, 0, 0, 0, title);
        } else {
            thumb.setImageDrawable(ImgUtil.createTextDrawable(title));
        }
    }
}
