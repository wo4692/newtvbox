package com.github.tvbox.osc.pin.person;

import android.text.TextUtils;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.6 人物全部作品页（{@code PersonCreditsActivity}）7 列网格适配器：
 * 海报满列宽（160×240，2:3 FIT_CENTER），片名 1 行 + 年份 / 角色 1 行。
 */
public class PersonCreditGridAdapter extends BaseQuickAdapter<TmdbCredit, BaseViewHolder> {

    public PersonCreditGridAdapter() {
        super(R.layout.item_person_credit_grid, new ArrayList<TmdbCredit>());
    }

    @Override
    protected void convert(BaseViewHolder helper, TmdbCredit c) {
        if (c == null) return;
        String title = TextUtils.isEmpty(c.title) ? c.titleOrig : c.title;
        helper.setText(R.id.tvCreditGridTitle, title);
        StringBuilder sub = new StringBuilder();
        if (c.year > 0) sub.append(c.year);
        String role = c.roleLabel();
        if (!TextUtils.isEmpty(role)) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(role);
        }
        helper.setText(R.id.tvCreditGridSub, sub.toString());

        ImageView poster = helper.getView(R.id.ivCreditGridPoster);
        int w = AutoSizeUtils.mm2px(poster.getContext(), 160);
        int h = AutoSizeUtils.mm2px(poster.getContext(), 240);
        String url = TextUtils.isEmpty(c.posterPath) ? "" : (PinConfig.IMG_POSTER + c.posterPath);
        ImgUtil.load(url, poster, 6, w, h, title, ImageView.ScaleType.FIT_CENTER);
    }
}
