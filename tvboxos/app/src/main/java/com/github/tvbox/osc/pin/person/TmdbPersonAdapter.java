package com.github.tvbox.osc.pin.person;

import android.text.TextUtils;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;
import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.2 搜索页顶部「影人」横条适配器。
 */
public class TmdbPersonAdapter extends BaseQuickAdapter<TmdbPerson.Item, BaseViewHolder> {

    public TmdbPersonAdapter() {
        super(R.layout.item_pin_person, new ArrayList<TmdbPerson.Item>());
    }

    @Override
    protected void convert(BaseViewHolder helper, TmdbPerson.Item item) {
        if (item == null) return;
        helper.setText(R.id.tvPersonName, item.pickName());
        List<String> lines = item.nameLines();
        helper.setText(R.id.tvPersonSub, lines.size() > 1 ? lines.get(1) : "");
        helper.setText(R.id.tvPersonDept, item.departmentLabel());
        ImageView avatar = helper.getView(R.id.ivPersonAvatar);
        String url = TextUtils.isEmpty(item.profilePath) ? "" : (PinConfig.IMG_POSTER + item.profilePath);
        ImgUtil.load(url, avatar, 6,
                AutoSizeUtils.mm2px(avatar.getContext(), 50),
                AutoSizeUtils.mm2px(avatar.getContext(), 50), item.pickName());
    }
}
