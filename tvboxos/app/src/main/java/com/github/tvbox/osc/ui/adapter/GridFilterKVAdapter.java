package com.github.tvbox.osc.ui.adapter;

import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.owen.tvrecyclerview.widget.TvRecyclerView;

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

    /**
     * v3.1.2：仅对选中态发生变化的条目调用 {@code notifyItemChanged}，
     * 替代全量 {@code notifyDataSetChanged}，从源头避免 TV 焦点重置。
     * 调用前由 LocalFilterPanel 记录选中位置，刷新后恢复焦点。
     */
    public void setSelectedKeepFocus(Collection<String> values, TvRecyclerView rv) {
        HashSet<String> next = new HashSet<String>();
        if (values != null) next.addAll(values);
        ArrayList<Integer> changed = new ArrayList<Integer>();
        for (int i = 0; i < getData().size(); i++) {
            String item = getData().get(i);
            boolean before = selected.contains(item);
            boolean after = next.contains(item);
            if (before != after) changed.add(Integer.valueOf(i));
        }
        selected.clear();
        selected.addAll(next);
        if (changed.isEmpty()) return;
        final int pos = rv == null ? -1 : rv.getSelectedPosition();
        final android.view.View focused = rv == null ? null : rv.getFocusedChild();
        for (Integer idx : changed) notifyItemChanged(idx.intValue());
        if (rv != null) {
            rv.post(new Runnable() {
                @Override
                public void run() {
                    if (pos >= 0 && pos < getData().size()) rv.setSelectedPosition(pos);
                    if (focused != null) focused.requestFocus();
                }
            });
        }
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
