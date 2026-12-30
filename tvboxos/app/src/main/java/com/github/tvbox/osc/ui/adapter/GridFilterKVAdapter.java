package com.github.tvbox.osc.ui.adapter;

import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.util.focus.FocusCoordinator;
import com.owen.tvrecyclerview.widget.TvRecyclerView;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;

/**
 * v3.1.3 筛选「焦点 → 确认」两步动作统一输入状态机：
 * <ul>
 *   <li>遥控器方向键：不拦截，仅由 {@code OnFocusChangeListener} 更新 {@code focusPos} 与焦点框视觉，不触发选中；</li>
 *   <li>遥控器确认键（DPAD_CENTER / ENTER / NUMPAD_ENTER）：DOWN 消费防 click，UP 触发一次确认；</li>
 *   <li>鼠标/触摸：第一次点击未聚焦项只移焦点（不选中），再次点击已聚焦同一项才确认。</li>
 * </ul>
 * 适配器只负责输入判定与选中高亮，业务状态修改由 {@link OnConfirmListener} 订阅方完成。
 */
public class GridFilterKVAdapter extends BaseQuickAdapter<String, BaseViewHolder> {

    public interface OnConfirmListener {
        void onConfirm(int position);
    }

    private final HashSet<String> selected = new HashSet<>();
    private OnConfirmListener confirmListener;
    /** 本行逻辑焦点位置（适配器自有真值，不依赖 touch mode 真实焦点） */
    private int focusPos = -1;
    /** 最近一次触摸 ACTION_DOWN 的位置与时刻（用于判定本次 click 是否来自触摸） */
    private int lastTouchDownPos = -1;
    private long lastTouchDownTime = 0L;
    /**
     * v3.1.3 审查 M1：ACTION_DOWN 瞬间（早于框架 onTouchEvent 对 focusableInTouchMode 视图的
     * requestFocus）快照的"按下前逻辑焦点"。首击未聚焦项用该快照判断，避免框架先把 focusPos 改成本项导致误确认。
     */
    private int touchDownFocusPos = -1;
    /** 最近一次输入是否来自触摸（供回焦 I1 选择 requestFocusFromTouch / requestFocus） */
    private boolean touchModeInput = false;
    private boolean confirming = false;

    public GridFilterKVAdapter() {
        super(R.layout.item_grid_filter_value, new ArrayList<String>());
    }

    public void setOnConfirmListener(OnConfirmListener listener) {
        this.confirmListener = listener;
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

    /** v3.1.3：单选回显/刷新走局部 {@code notifyItemChanged}，保留焦点（供其它分类筛选面板使用）。 */
    public void setSelectedValueKeepFocus(String value, TvRecyclerView rv) {
        ArrayList<String> next = new ArrayList<String>();
        if (value != null && !value.isEmpty()) next.add(value);
        setSelectedKeepFocus(next, rv);
    }

    /**
     * 仅对选中态发生变化的条目调用 {@code notifyItemChanged}，替代全量 {@code notifyDataSetChanged}，
     * 避免 TV 焦点重置；刷新后按 {@code focusPos} 优先 {@code requestFocusFromTouch()} 再 {@code requestFocus()} 恢复。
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
        if (changed.isEmpty()) {
            // 审查 G7：选中值未变时不重排，避免对无关条目触发焦点/视觉抖动；
            // 需要回焦的调用方（确认后内部已处理）可继续依赖本方法的前置 setSelectedValue/setSelected 路径。
            return;
        }
        for (Integer idx : changed) notifyItemChanged(idx.intValue());
        if (rv != null) {
            final int fp = focusPos;
            final int selPos = rv.getSelectedPosition();
            final boolean fromTouch = touchModeInput;
            rv.post(new Runnable() {
                @Override
                public void run() {
                    if (restoreFocus(rv, fp, fromTouch)) return;
                    if (restoreFocus(rv, selPos, fromTouch)) return;
                    // 外层 fallback：两项都取不到时至少把列表本身拉回焦点，交还遥控器导航链路
                    if (!rv.hasFocus()) rv.requestFocus();
                }
            });
        }
    }

    /**
     * v3.1.3 审查 I1：按输入来源选择回焦方式（触摸 → {@code requestFocusFromTouch} 保持 touch mode；
     * 遥控 → {@code requestFocus} 不把窗口切进 touch mode），并返回真实结果供外层 fallback。
     */
    private boolean restoreFocus(TvRecyclerView rv, int pos, boolean fromTouch) {
        if (rv == null || pos < 0 || pos >= getData().size()) return false;
        RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(pos);
        if (vh == null || vh.itemView == null) return false;
        rv.setSelectedPosition(pos);
        vh.itemView.setActivated(true);
        return fromTouch ? vh.itemView.requestFocusFromTouch() : vh.itemView.requestFocus();
    }

    private void confirm(int pos) {
        if (confirming) return;
        if (pos < 0 || pos >= getData().size()) return;
        if (confirmListener == null) return;
        confirming = true;
        try {
            confirmListener.onConfirm(pos);
        } finally {
            confirming = false;
        }
    }

    /** 触摸首击未聚焦项：只移焦点，不选中、不查询。 */
    private void moveFocusOnly(View v, int pos) {
        focusPos = pos;
        ViewParent parent = v.getParent();
        if (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != null) child.setActivated(child == v);
            }
        }
        v.setActivated(true);
        if (parent instanceof TvRecyclerView) {
            ((TvRecyclerView) parent).setSelectedPosition(pos);
        }
        v.requestFocusFromTouch();
    }

    private static int positionOf(View v) {
        if (v == null) return -1;
        ViewParent parent = v.getParent();
        if (!(parent instanceof RecyclerView)) return -1;
        RecyclerView rv = (RecyclerView) parent;
        RecyclerView.ViewHolder vh = rv.getChildViewHolder(v);
        if (vh == null) return -1;
        int p = vh.getAdapterPosition();
        if (p == RecyclerView.NO_POSITION) p = vh.getLayoutPosition();
        return p;
    }

    @Override
    protected void convert(final BaseViewHolder helper, String item) {
        helper.setText(R.id.filterValue, item);
        // v3.1.27：本适配器已有独立的「焦点 → 确认」两步状态机，向全局闸门注册幂等豁免
        FocusCoordinator.registerExempt(helper.itemView);
        final TextView val = helper.getView(R.id.filterValue);
        if (val == null) return;
        FocusCoordinator.registerExempt(val);
        boolean on = selected.contains(item);
        int pos = helper.getLayoutPosition();
        val.setSelected(on);
        val.setActivated(pos == focusPos || val.isFocused());
        val.getPaint().setFakeBoldText(on);
        val.setTextColor(ContextCompat.getColor(val.getContext(),
                on ? R.color.color_02F8E1 : R.color.color_FFFFFF));

        // 焦点变更只更新焦点框，不触发确认
        val.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                int p = positionOf(v);
                if (hasFocus) {
                    if (p >= 0) focusPos = p;
                    v.setActivated(true);
                } else {
                    v.setActivated(false);
                    if (p >= 0 && focusPos == p) focusPos = -1;
                }
            }
        });
        // 遥控器确认键：DOWN 消费（防合成 click），UP 触发确认；确认键语义不看时间窗
        val.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                touchModeInput = false;
                if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER
                        && keyCode != KeyEvent.KEYCODE_ENTER
                        && keyCode != KeyEvent.KEYCODE_NUMPAD_ENTER) {
                    return false;
                }
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    return true;
                }
                if (event.getAction() == KeyEvent.ACTION_UP && event.getRepeatCount() == 0) {
                    int p = positionOf(v);
                    if (p >= 0) {
                        focusPos = p;
                        confirm(p);
                    }
                }
                return true;
            }
        });
        // 触摸/鼠标按下记录来源；ACTION_DOWN 早于框架 requestFocus，用于快照"按下前逻辑焦点"（审查 M1）
        val.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getAction();
                if (action == MotionEvent.ACTION_DOWN) {
                    lastTouchDownTime = SystemClock.uptimeMillis();
                    lastTouchDownPos = positionOf(v);
                    touchDownFocusPos = focusPos;
                    touchModeInput = true;
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    lastTouchDownPos = -1;
                }
                return false;
            }
        });
        val.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int p = positionOf(v);
                if (p < 0) return;
                if (lastTouchDownPos == p) {
                    // 该 click 由本次触摸合成：一律按触摸语义处理（不受 600ms 长按窗口影响），并立即消费防串项
                    lastTouchDownPos = -1;
                    touchModeInput = true;
                    if (touchDownFocusPos != p) {
                        moveFocusOnly(v, p);
                    } else {
                        confirm(p);
                    }
                    return;
                }
                // 非触摸合成 click（无障碍/外部 performClick 等）：按确认处理
                lastTouchDownTime = 0L;
                confirm(p);
            }
        });
    }
}
