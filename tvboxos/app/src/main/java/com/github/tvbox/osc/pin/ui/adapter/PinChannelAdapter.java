package com.github.tvbox.osc.pin.ui.adapter;

import android.text.TextUtils;
import android.view.View;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.match.ChannelEntry;

import java.util.ArrayList;

/** 右栏「播放源」列表适配器（显示中频道的匹配结果）。 */
public class PinChannelAdapter extends BaseQuickAdapter<ChannelEntry, BaseViewHolder> {

    public PinChannelAdapter() {
        super(R.layout.item_work_channel, new ArrayList<ChannelEntry>());
    }

    @Override
    protected void convert(BaseViewHolder helper, ChannelEntry item) {
        if (item == null) return;
        helper.setText(R.id.tvChannelName, item.displayName());
        StringBuilder note = new StringBuilder();
        if (!TextUtils.isEmpty(item.vodName)) note.append(item.vodName);
        if (item.year > 0) {
            if (note.length() > 0) note.append("  ");
            note.append(item.year);
        }
        if (!TextUtils.isEmpty(item.note)) {
            if (note.length() > 0) note.append("  ·  ");
            note.append(item.note);
        }
        if (TextUtils.isEmpty(note.toString())) note.append(item.seed ? "已绑定片源" : "已匹配");
        helper.setText(R.id.tvChannelNote, note.toString());
        String badge = item.badge == null ? "" : item.badge.trim();
        helper.setText(R.id.tvChannelBadge, badge);
        helper.getView(R.id.tvChannelBadge).setVisibility(TextUtils.isEmpty(badge) ? View.GONE : View.VISIBLE);
        helper.setText(R.id.tvChannelArrow, item.seed ? "▶" : ">");
    }
}
