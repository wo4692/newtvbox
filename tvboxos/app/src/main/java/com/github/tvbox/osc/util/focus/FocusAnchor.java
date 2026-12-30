package com.github.tvbox.osc.util.focus;

import android.view.View;
import android.view.ViewParent;

import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.owen.tvrecyclerview.widget.TvRecyclerView;

import java.util.Collections;
import java.util.List;
import java.util.WeakHashMap;

/**
 * v3.1.27 异步刷新回焦锚点：以稳定 key（如 {@code sourceKey|vodId}、{@code tmdbId}）为主、
 * 位置为兜底，在 {@code setNewData} / {@code notifyDataSetChanged} 之后把真实焦点恢复到同一条目。
 *
 * <p>锚点按 RecyclerView 弱引用保存；焦点变化监听自动记锚，业务侧也可在刷新前显式调用
 * {@link FocusCoordinator#rememberAnchor(RecyclerView, int, String, boolean)} 指定稳定 key
 * 及失焦前列表是否持有焦点。</p>
 */
public final class FocusAnchor {

    /** 由业务适配器提供条目 → 稳定 key 的映射；返回 null 表示该项不作为锚点。 */
    public interface KeyExtractor {
        String keyOf(Object item, int position, View focusedView);

        /** 扫描匹配用的候选 key 集合；行式适配器应返回行内所有可聚焦项的稳定 key。 */
        default List<String> keysOf(Object item, int position) {
            String key = keyOf(item, position, null);
            return key == null ? null : Collections.singletonList(key);
        }
    }

    private static final class Anchor {
        int position = -1;
        String stableKey = null;
        /** S4：记锚瞬间列表是否持有焦点；false 时 restore 绝不抢焦。 */
        boolean hadFocus = false;
    }

    private static final WeakHashMap<RecyclerView, Anchor> ANCHORS =
            new WeakHashMap<RecyclerView, Anchor>();
    private static final WeakHashMap<RecyclerView.Adapter<?>, KeyExtractor> EXTRACTORS =
            new WeakHashMap<RecyclerView.Adapter<?>, KeyExtractor>();

    private FocusAnchor() {
    }

    public static void setKeyExtractor(RecyclerView.Adapter<?> adapter, KeyExtractor extractor) {
        if (adapter == null) return;
        if (extractor == null) EXTRACTORS.remove(adapter);
        else EXTRACTORS.put(adapter, extractor);
    }

    /** 兼容旧 3 参调用：默认 didn't hold focus，不主动抢焦。 */
    public static void remember(RecyclerView rv, int position, String stableKey) {
        remember(rv, position, stableKey, false);
    }

    public static void remember(RecyclerView rv, int position, String stableKey, boolean hadFocus) {
        if (rv == null) return;
        Anchor a = ANCHORS.get(rv);
        if (a == null) {
            a = new Anchor();
            ANCHORS.put(rv, a);
        }
        a.position = position;
        a.stableKey = stableKey;
        a.hadFocus = hadFocus;
    }

    /** 焦点变化时由全局监听调用，按已注册的 KeyExtractor 计算稳定 key。 */
    static void rememberFromFocus(RecyclerView rv, int position, View focusedView) {
        if (rv == null || rv.getAdapter() == null) return;
        RecyclerView.Adapter<?> adapter = rv.getAdapter();
        KeyExtractor extractor = EXTRACTORS.get(adapter);
        String key = null;
        if (extractor != null && position >= 0 && position < adapter.getItemCount()) {
            try {
                key = extractor.keyOf(itemAt(adapter, position), position, focusedView);
            } catch (Throwable ignored) {
                key = null;
            }
        }
        remember(rv, position, key, true);
    }

    /** 在 {@code rv.post} 中回焦；最多重试 4 拍等待布局完成。 */
    public static void restore(final RecyclerView rv) {
        if (rv == null) return;
        final Anchor anchor = ANCHORS.get(rv);
        // S4：只有刷新前确实由本列表持焦，才允许回焦，避免抢走 Tab/按钮/弹窗焦点
        if (anchor == null || !anchor.hadFocus
                || (anchor.position < 0 && anchor.stableKey == null)) return;
        final int column = columnOf(anchor.stableKey);
        final String baseKey = anchor.stableKey == null ? null : stripColumn(anchor.stableKey);
        rv.post(new Runnable() {
            int tries = 0;

            @Override
            public void run() {
                View cur = rv.findFocus();
                // 焦点落在列表容器自身（子节点被 setNewData 冲掉）时仍应回焦到锚点卡片
                if (cur != null && cur != rv && cur.isAttachedToWindow()) return;
                int pos = resolvePosition(rv, anchor, baseKey);
                if (pos < 0) {
                    if (++tries < 4) rv.postDelayed(this, 80);
                    return;
                }
                RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(pos);
                if (vh == null || vh.itemView == null) {
                    try {
                        rv.scrollToPosition(pos);
                    } catch (Throwable ignored) {
                    }
                    if (++tries < 4) rv.postDelayed(this, 80);
                    return;
                }
                // M1：按 anchor 的 #column 定位行内第 N 个可聚焦子 View，找不到再退首项
                View child = column >= 0
                        ? findNthFocusable(vh.itemView, column) : null;
                if (child == null) child = findFirstFocusable(vh.itemView);
                if (child != null && FocusCoordinator.requestRealFocus(child)) {
                    FocusCoordinator.syncDerivedVisual(child);
                }
            }
        });
    }

    private static String stripColumn(String key) {
        int hash = key.lastIndexOf('#');
        if (hash <= 0 || hash == key.length() - 1) return key;
        try {
            Integer.parseInt(key.substring(hash + 1));
            return key.substring(0, hash);
        } catch (NumberFormatException ignored) {
            return key;
        }
    }

    private static int columnOf(String key) {
        if (key == null) return -1;
        int hash = key.lastIndexOf('#');
        if (hash <= 0 || hash == key.length() - 1) return -1;
        try {
            int column = Integer.parseInt(key.substring(hash + 1));
            return column >= 0 ? column : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static int resolvePosition(RecyclerView rv, Anchor anchor, String baseKey) {
        RecyclerView.Adapter<?> adapter = rv.getAdapter();
        if (adapter == null) return -1;
        int count = adapter.getItemCount();
        if (baseKey != null) {
            KeyExtractor extractor = EXTRACTORS.get(adapter);
            if (extractor != null) {
                for (int i = 0; i < count; i++) {
                    try {
                        List<String> candidates = extractor.keysOf(itemAt(adapter, i), i);
                        if (candidates != null && candidates.contains(baseKey)) return i;
                    } catch (Throwable ignored) {
                    }
                }
                // 稳定 key 存在但已不在新数据中：不回退到错位位置，交还列表自身焦点
                return -1;
            }
        }
        return anchor.position >= 0 && anchor.position < count ? anchor.position : -1;
    }

    private static Object itemAt(RecyclerView.Adapter<?> adapter, int position) {
        if (adapter instanceof BaseQuickAdapter && position >= 0) {
            return ((BaseQuickAdapter<?, ?>) adapter).getItem(position);
        }
        return null;
    }

    /** 行内第 index（0 起）个可聚焦子 View；遇到已可聚焦卡片不深入其内部。 */
    private static View findNthFocusable(View view, int index, int[] count) {
        if (view == null || view.getVisibility() != View.VISIBLE) return null;
        if (view.isFocusable()) {
            if (count[0] == index) return view;
            count[0]++;
            return null;
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findNthFocusable(group.getChildAt(i), index, count);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View findNthFocusable(View root, int index) {
        return findNthFocusable(root, index, new int[1]);
    }

    private static View findFirstFocusable(View view) {
        if (view == null) return null;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findFirstFocusable(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return view.isFocusable() && view.getVisibility() == View.VISIBLE ? view : null;
    }

    /** 找到 {@code target} 所属的 RecyclerView 直接子项位置。 */
    public static int positionOf(RecyclerView rv, View target) {
        if (rv == null || target == null) return -1;
        View child = target;
        while (child != null && child.getParent() != rv) {
            ViewParent parent = child.getParent();
            child = parent instanceof View ? (View) parent : null;
        }
        if (child == null) return -1;
        RecyclerView.ViewHolder vh = rv.getChildViewHolder(child);
        if (vh == null) return -1;
        int pos = vh.getAdapterPosition();
        if (pos == RecyclerView.NO_POSITION) pos = vh.getLayoutPosition();
        return pos;
    }

    static RecyclerView findRecyclerViewAncestor(View view) {
        View cur = view;
        while (cur != null) {
            if (cur instanceof RecyclerView) return (RecyclerView) cur;
            ViewParent parent = cur.getParent();
            cur = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    static void syncSelectedPosition(RecyclerView rv, int pos) {
        if (rv instanceof TvRecyclerView && pos >= 0) {
            ((TvRecyclerView) rv).setItemActivated(pos);
        }
    }
}
