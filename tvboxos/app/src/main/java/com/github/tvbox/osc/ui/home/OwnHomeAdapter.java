package com.github.tvbox.osc.ui.home;

import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.content.ChartCard;
import com.github.tvbox.osc.pin.image.PosterResolver;

import java.util.ArrayList;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * 5 列海报网格统一适配器：TMDB 卡与外源榜卡共用同一展示体，带 10 分制评分角标与片名。
 */
public final class OwnHomeAdapter extends BaseQuickAdapter<ChartCard, BaseViewHolder> {

    public OwnHomeAdapter() {
        super(R.layout.item_own_home_card, new ArrayList<ChartCard>());
    }

    @Override
    protected void convert(BaseViewHolder helper, ChartCard item) {
        if (item == null) return;
        TextView tvTitle = helper.getView(R.id.tvTitle);
        TextView tvSubtitle = helper.getView(R.id.tvSubtitle);
        TextView tvScore = helper.getView(R.id.tvScore);
        TextView tvSource = helper.getView(R.id.tvSource);
        ImageView ivPoster = helper.getView(R.id.ivPoster);

        tvTitle.setText(item.displayTitle);
        if (!TextUtils.isEmpty(item.displaySubtitle)) {
            tvSubtitle.setText(item.displaySubtitle);
            tvSubtitle.setVisibility(View.VISIBLE);
        } else {
            tvSubtitle.setVisibility(View.GONE);
        }
        if (!TextUtils.isEmpty(item.displayScore)) {
            tvScore.setText(item.displayScore);
            tvScore.setVisibility(View.VISIBLE);
        } else {
            tvScore.setVisibility(View.GONE);
        }
        if (!item.isTmdb() && !TextUtils.isEmpty(item.scoreSource)) {
            tvSource.setText(item.scoreSource);
            tvSource.setVisibility(View.VISIBLE);
        } else {
            tvSource.setVisibility(View.GONE);
        }

        int radius = AutoSizeUtils.mm2px(mContext, 10);
        int w = AutoSizeUtils.mm2px(mContext, 214);
        int h = AutoSizeUtils.mm2px(mContext, 280);
        // 卡片统一走 PosterResolver：TMDB 相对路径/任意尺寸收敛到 w500；外源非 TMDB 地址原样透传；禁源站 pic
        PosterResolver.loadCard(item.displayPoster, "", "", ivPoster,
                radius, w, h, item.displayTitle);
    }
}
