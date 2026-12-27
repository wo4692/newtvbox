package com.github.tvbox.osc.pin.search;

import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;
import java.util.Locale;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.4 TMDB 搜索影视网格适配器（{@code item_tmdb_search_video}）。
 *
 * <p>标题最多 2 行换行（不 singleLine/marquee）；类型标签「电影 / 剧集」由
 * {@link TmdbVideoItem#typeLabel()} 给出；无海报时用首字占位图（同尺寸）。</p>
 */
public class TmdbSearchVideoAdapter extends BaseQuickAdapter<TmdbVideoItem, BaseViewHolder> {

    public TmdbSearchVideoAdapter() {
        super(R.layout.item_tmdb_search_video, new ArrayList<TmdbVideoItem>());
    }

    @Override
    protected void convert(BaseViewHolder helper, TmdbVideoItem item) {
        if (item == null) return;
        String title = TextUtils.isEmpty(item.title) ? item.originalTitle : item.title;
        helper.setText(R.id.tvVideoTitle, title);
        helper.setText(R.id.tvVideoType, item.typeLabel());

        TextView tvYear = helper.getView(R.id.tvVideoYear);
        if (item.year > 0) {
            tvYear.setText(String.valueOf(item.year));
            tvYear.setVisibility(View.VISIBLE);
        } else {
            tvYear.setText("");
            tvYear.setVisibility(View.GONE);
        }

        TextView tvRating = helper.getView(R.id.tvVideoRating);
        if (item.voteAvg > 0) {
            tvRating.setText(String.format(Locale.ROOT, "%.1f", item.voteAvg));
            tvRating.setVisibility(View.VISIBLE);
        } else {
            tvRating.setText("");
            tvRating.setVisibility(View.GONE);
        }

        ImageView poster = helper.getView(R.id.ivPoster);
        // 审查 S1：必须走 7 参重载显式 FIT_CENTER（6 参会强制 CENTER_CROP 裁掉 2:3 竖海报约 40%）；
        // override 宽度按 4 列网格实际列宽（内容宽 1200 − 间距 ≈ 280mm）匹配，避免无意义二次缩放。
        int w = AutoSizeUtils.mm2px(poster.getContext(), 280);
        int h = AutoSizeUtils.mm2px(poster.getContext(), 240);
        if (!TextUtils.isEmpty(item.posterPath)) {
            ImgUtil.load(PinConfig.IMG_POSTER + item.posterPath, poster, 6, w, h, title,
                    ImageView.ScaleType.FIT_CENTER);
        } else {
            poster.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ImgUtil.load("", poster, 6, w, h, title, ImageView.ScaleType.FIT_CENTER);
        }
    }
}
