package com.github.tvbox.osc.pin.ui.adapter;

import android.view.View;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;

import java.util.ArrayList;
import java.util.List;

/** 单选标签（评分下限 / 排序）适配器，复用 item_pin_chip 视觉。 */
public class PinLabelAdapter extends BaseQuickAdapter<String, BaseViewHolder> {

    private final List<String> labels = new ArrayList<>();
    private int selectedIndex;

    public PinLabelAdapter() {
        super(R.layout.item_pin_chip, new ArrayList<String>());
    }

    public void setLabels(List<String> data, int selected) {
        labels.clear();
        if (data != null) labels.addAll(data);
        selectedIndex = selected;
        setNewData(new ArrayList<>(labels));
    }

    public void setSelectedIndex(int index) {
        selectedIndex = index;
        notifyDataSetChanged();
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    @Override
    protected void convert(BaseViewHolder helper, String item) {
        int position = helper.getLayoutPosition();
        boolean selected = position == selectedIndex;
        helper.setText(R.id.tvChip, selected ? ("✓ " + item) : (item == null ? "" : item));
        View view = helper.itemView;
        view.setSelected(selected);
        view.setContentDescription(item);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
    }
}
