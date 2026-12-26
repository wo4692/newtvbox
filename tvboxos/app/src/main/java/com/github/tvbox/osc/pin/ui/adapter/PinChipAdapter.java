package com.github.tvbox.osc.pin.ui.adapter;

import android.view.View;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.model.PinGenreOption;

import java.util.ArrayList;
import java.util.List;

/** 片库筛选页的题材多选 chip 适配器（选中打 ✓，itemView 用 bg_pin_chip selector）。 */
public class PinChipAdapter extends BaseQuickAdapter<PinGenreOption, BaseViewHolder> {

    private final List<String> selectedIds = new ArrayList<>();

    public PinChipAdapter() {
        super(R.layout.item_pin_chip, new ArrayList<PinGenreOption>());
    }

    public void setSelected(List<PinGenreOption> selected) {
        selectedIds.clear();
        if (selected != null) {
            for (PinGenreOption o : selected) {
                if (o != null && o.id != null) selectedIds.add(o.id);
            }
        }
        notifyDataSetChanged();
    }

    public void toggleLocal(PinGenreOption option) {
        if (option == null || option.id == null) return;
        if (selectedIds.contains(option.id)) selectedIds.remove(option.id);
        else selectedIds.add(option.id);
        notifyDataSetChanged();
    }

    public boolean isSelected(PinGenreOption option) {
        return option != null && option.id != null && selectedIds.contains(option.id);
    }

    @Override
    protected void convert(BaseViewHolder helper, PinGenreOption item) {
        if (item == null) return;
        boolean selected = isSelected(item);
        helper.setText(R.id.tvChip, selected ? ("✓ " + item.display()) : item.display());
        View view = helper.itemView;
        view.setSelected(selected);
        view.setContentDescription(item.display());
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
    }
}
