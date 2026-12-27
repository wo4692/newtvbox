package com.github.tvbox.osc.pin.person;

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
import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.4 搜索新结果页「影人」卡片适配器（{@code item_tmdb_person_card}）。
 *
 * <p>卡片宽 vs_130、头像 vs_80×vs_80；无头像用 {@link ImgUtil#createTextDrawable(String)}
 * 同尺寸首字占位；姓名 ts_20 加粗最多 2 行换行；副文案显示英文名/原文名；部门与代表作
 * （known_for）辅助区分同名影人。</p>
 */
public class TmdbPersonAdapter extends BaseQuickAdapter<TmdbPerson.Item, BaseViewHolder> {

    public TmdbPersonAdapter() {
        super(R.layout.item_tmdb_person_card, new ArrayList<TmdbPerson.Item>());
    }

    @Override
    protected void convert(BaseViewHolder helper, TmdbPerson.Item item) {
        if (item == null) return;
        final String name = item.pickName();
        helper.setText(R.id.tvPersonName, name);

        // 副文案：英文名 / 原文名（最多 2 行，换行显示）
        List<String> lines = item.nameLines();
        StringBuilder sub = new StringBuilder();
        for (int i = 1; i < lines.size(); i++) {
            String s = lines.get(i);
            if (TextUtils.isEmpty(s)) continue;
            if (sub.length() > 0) sub.append(" / ");
            sub.append(s);
        }
        TextView tvSub = helper.getView(R.id.tvPersonSub);
        if (sub.length() > 0) {
            tvSub.setText(sub.toString());
            tvSub.setVisibility(View.VISIBLE);
        } else {
            tvSub.setText("");
            tvSub.setVisibility(View.GONE);
        }

        helper.setText(R.id.tvPersonDept, item.departmentLabel());

        TextView tvKnown = helper.getView(R.id.tvPersonKnown);
        String known = item.knownForLabel();
        if (TextUtils.isEmpty(known)) {
            tvKnown.setText("");
            tvKnown.setVisibility(View.GONE);
        } else {
            tvKnown.setText(known);
            tvKnown.setVisibility(View.VISIBLE);
        }

        ImageView avatar = helper.getView(R.id.ivPersonAvatar);
        int size = AutoSizeUtils.mm2px(avatar.getContext(), 80);
        if (!TextUtils.isEmpty(item.profilePath)) {
            ImgUtil.load(PinConfig.IMG_POSTER + item.profilePath, avatar, 6, size, size, name);
        } else {
            // 无头像：同尺寸（vs_80×vs_80）首字占位，避免空白与布局跳动
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ImgUtil.load("", avatar, 6, size, size, name);
        }
    }
}
