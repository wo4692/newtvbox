package com.github.tvbox.osc.ui.adapter;

import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;

public class GridFilterKVAdapter extends BaseQuickAdapter<String, BaseViewHolder> {

    private final HashSet<String> selected = new HashSet<>();

    public GridFilterKVAdapter() {
        super(R.layout.item_grid_filter_value, new ArrayList<String>());
    }

    public void setSelected(Collection<String> values) {
        selected.clear();
        if (values != null) selected.addAll(values);
        notifyDataSetChanged();
    }

    public void setSelectedValue(String value) {
        selected.clear();
        if (value != null && !value.isEmpty()) selected.add(value);
        notifyDataSetChanged();
    }

    @Override
    protected void convert(BaseViewHolder helper, String item) {
        helper.setText(R.id.filterValue, item);
        TextView val = helper.getView(R.id.filterValue);
        if (val != null) {
            boolean on = selected.contains(item);
            val.getPaint().setFakeBoldText(on);
            val.setTextColor(ContextCompat.getColor(val.getContext(),
                    on ? R.color.color_02F8E1 : R.color.color_FFFFFF));
        }
    }
}
