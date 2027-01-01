package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.ui.adapter.GridFilterKVAdapter;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;

public class GridFilterDialog extends BaseDialog {
    public LinearLayout filterRoot;

    public GridFilterDialog(@NonNull @NotNull Context context) {
        super(context);
        setCanceledOnTouchOutside(false);
        setCancelable(true);
        setContentView(R.layout.dialog_grid_filter);
        filterRoot = findViewById(R.id.filterRoot);

        bindOutsideTouchDismiss();
    }

    public interface Callback {
        void change();
    }

    private boolean dismissRefreshEnabled = true;

    /** v3.1.2：两个本地库接管分类确认键即时生效，关闭面板时不再重复刷新。 */
    public void setDismissRefreshEnabled(boolean enabled) {
        dismissRefreshEnabled = enabled;
    }

    public void setOnDismiss(Callback callback) {
        // v3.1.27：BaseDialog.setOnDismissListener 已链式追加，此处不再覆盖前序监听
        setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialogInterface) {
                if (dismissRefreshEnabled && selectChange) {
                    callback.change();
                }
            }
        });
    }

    public void setData(MovieSort.SortData sortData) {
        if (sortData == null || sortData.filters == null) return;
        if (sortData.filterSelect == null) sortData.filterSelect = new java.util.HashMap<String, String>();
        ArrayList<MovieSort.SortFilter> filters = sortData.filters;
        for (MovieSort.SortFilter filter : filters) {
            if (filter == null || filter.values == null || filter.values.isEmpty()) continue;
            View line = LayoutInflater.from(getContext()).inflate(R.layout.item_grid_filter, null);
            ((TextView) line.findViewById(R.id.filterName)).setText(filter.name);
            TvRecyclerView gridView = line.findViewById(R.id.mFilterKv);
            gridView.setHasFixedSize(true);
            gridView.setLayoutManager(new V7LinearLayoutManager(getContext(), 0, false));
            final GridFilterKVAdapter filterKVAdapter = new GridFilterKVAdapter();
            gridView.setAdapter(filterKVAdapter);
            final String key = filter.key;
            final ArrayList<String> values = new ArrayList<>(filter.values.keySet());
            final ArrayList<String> keys = new ArrayList<>(filter.values.values());
            // v3.1.1 审查 M1：高亮改由适配器选中态驱动（setSelectedValue → notifyDataSetChanged），
            // 不再手动维护 item view 引用，彻底消除「取消已选项时 pre==null」的 NPE；
            // 同时回显已生效的筛选项（再次打开面板能看出上次选了什么）。
            filterKVAdapter.setOnConfirmListener(new GridFilterKVAdapter.OnConfirmListener() {
                @Override
                public void onConfirm(int position) {
                    if (position < 0 || position >= keys.size()) return;
                    selectChange = true;
                    String filterSelect = sortData.filterSelect.get(key);
                    if (filterSelect == null || !filterSelect.equals(keys.get(position))) {
                        sortData.filterSelect.put(key, keys.get(position));
                        filterKVAdapter.setSelectedValueKeepFocus(values.get(position), gridView);
                    } else {
                        sortData.filterSelect.remove(key);
                        filterKVAdapter.setSelectedValueKeepFocus(null, gridView);
                    }
                }
            });
            filterKVAdapter.setNewData(values);
            // 回显：filterSelect 存的是原始值（values.values()），适配器显示的是文案（values.keySet()）
            String selected = sortData.filterSelect == null ? null : sortData.filterSelect.get(key);
            if (selected != null) {
                for (int i = 0; i < keys.size(); i++) {
                    if (selected.equals(keys.get(i))) {
                        filterKVAdapter.setSelectedValue(values.get(i));
                        break;
                    }
                }
            }
            filterRoot.addView(line);
        }
    }

    private boolean selectChange = false;

    /**
     * v3.1.1：本地库筛选面板（{@code LocalFilterPanel}）点选项后只改状态，调用本方法标记「有变更」；
     * 关闭面板（点外部/返回）时由 {@link #setOnDismiss(Callback)} 触发 forceRefresh。
     */
    public void setChanged() {
        selectChange = true;
    }

    public void show() {
        selectChange = false;
        super.show();
        WindowManager.LayoutParams layoutParams = getWindow().getAttributes();
        layoutParams.gravity = Gravity.BOTTOM;
        layoutParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
        layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
        layoutParams.dimAmount = 0f;
        getWindow().getDecorView().setPadding(0, 0, 0, 0);
        getWindow().setAttributes(layoutParams);
        requestFirstFilterFocus();
    }

    private void bindOutsideTouchDismiss() {
        View rootView = findViewById(R.id.root);
        rootView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (isTouchInsideFilter(event)) {
                    return false;
                }
                if (event.getAction() == MotionEvent.ACTION_UP) {
                    dismiss();
                    return true;
                }
                return event.getAction() == MotionEvent.ACTION_DOWN
                        || event.getAction() == MotionEvent.ACTION_MOVE
                        || event.getAction() == MotionEvent.ACTION_CANCEL;
            }
        });
    }

    private boolean isTouchInsideFilter(MotionEvent event) {
        return event.getX() >= filterRoot.getLeft()
                && event.getX() <= filterRoot.getRight()
                && event.getY() >= filterRoot.getTop()
                && event.getY() <= filterRoot.getBottom();
    }

    /**
     * v3.1.1 审查 I6：优先把焦点落到第一行筛选条的第一个选项（RecyclerView 子项），
     * 避免直接落在行容器（TvRecyclerView）上导致「还要再按一次方向键才选中条目」。
     * 若行还没布局出来，最多再等两拍；仍拿不到选项就退回原实现（首个可聚焦子 View）。
     */
    private void requestFirstFilterFocus() {
        final Runnable task = new Runnable() {
            int attempts = 0;

            @Override
            public void run() {
                if (filterRoot == null) return;
                View item = firstFocusableItem();
                if (item != null) {
                    item.requestFocus();
                    return;
                }
                if (attempts++ < 2) {
                    filterRoot.postDelayed(this, 120);
                    return;
                }
                View target = findFocusableChild(filterRoot);
                if (target != null) {
                    target.requestFocus();
                }
            }
        };
        filterRoot.postDelayed(task, 150);
    }

    /** 第一行筛选条里第一个可聚焦的选项 view（找不到返回 null）。 */
    private View firstFocusableItem() {
        if (filterRoot == null) return null;
        for (int i = 0; i < filterRoot.getChildCount(); i++) {
            View line = filterRoot.getChildAt(i);
            if (line == null) continue;
            View rv = line.findViewById(R.id.mFilterKv);
            if (rv instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) rv;
                for (int j = 0; j < group.getChildCount(); j++) {
                    View child = group.getChildAt(j);
                    if (child != null && child.isFocusable()) return child;
                }
            }
        }
        return null;
    }

    private View findFocusableChild(View view) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = findFocusableChild(group.getChildAt(i));
                if (child != null) {
                    return child;
                }
            }
        }
        return view.isFocusable() ? view : null;
    }

}
