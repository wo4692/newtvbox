package com.github.tvbox.osc.pin.local;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.ui.adapter.GridFilterKVAdapter;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * v3.1.1 两个接管分类（电影筛选 / 电视筛选）的筛选面板：复用原 {@code GridFilterDialog.filterRoot}
 * 与原 {@code item_grid_filter} 行样式 / {@code GridFilterKVAdapter} / TV 焦点行为。
 *
 * <p>v3.1.2：确认键选中/取消后立即回调 {@code onChanged}（→ GridFragment 本地即时刷新），
 * 行内仅局部刷新高亮并保持 TV 焦点；不再依赖关闭面板才刷新。</p>
 *
 * <ul>
 *   <li>电影：类型（TMDB 19 位·多选 AND）→ 地区 → 排序 → 年代 → 评分（多选并集）</li>
 *   <li>电视：类型（原行 不限/电视剧/综艺 单选→channelMask）→ 题材（TMDB 16 位·多选 AND）→
 *       地区 → 排序 → 年代 → 平台（暂不生效）→ 评分</li>
 * </ul>
 */
public final class LocalFilterPanel {

    private LocalFilterPanel() {
    }

    private interface Picker {
        void onPick(int position, GridFilterKVAdapter adapter, TvRecyclerView rv);
    }

    public static void populate(Context context, LinearLayout root, final MovieSort.SortData sortData,
                                int pinCat, final Runnable onChanged) {
        if (context == null || root == null || sortData == null) return;
        if (sortData.filterSelect == null) sortData.filterSelect = new HashMap<>();
        root.removeAllViews();

        if (pinCat == LocalCategory.TV) {
            // 1) 类型（原「类型」行：不限 / 电视剧 / 综艺）→ channelMask
            MovieSort.SortFilter typeRow = LocalCategory.findType(sortData);
            if (typeRow != null && typeRow.values != null && !typeRow.values.isEmpty()) {
                addSingleRow(context, root, TextUtils.isEmpty(typeRow.name) ? "类型" : typeRow.name,
                        typeRow, sortData, onChanged);
            }
            // 2) 题材（TMDB 剧集 16 官方题材，多选 AND；替代原「电视剧形式 + 综艺形式」）
            addGenreRow(context, root, "题材（可多选）", 1, sortData, onChanged);
            // 3~5) 地区 / 排序 / 年代
            addSingleRowByFilter(context, root, LocalCategory.findArea(sortData), "地区", sortData, onChanged);
            addSingleRowByFilter(context, root, LocalCategory.findSort(sortData), "排序", sortData, onChanged);
            addSingleRowByFilter(context, root, LocalCategory.findYear(sortData), "年代", sortData, onChanged);
            // 6) 平台（原行保留，但点击不生效、不过滤）
            addPlatformRow(context, root, LocalCategory.findPlatform(sortData), sortData);
            // 7) 评分（多选并集）
            addScoreRow(context, root, sortData, onChanged);
        } else {
            // 电影：类型（TMDB 19 位）→ 地区 → 排序 → 年代 → 评分
            addGenreRow(context, root, "类型（可多选）", 0, sortData, onChanged);
            addSingleRowByFilter(context, root, LocalCategory.findArea(sortData), "地区", sortData, onChanged);
            addSingleRowByFilter(context, root, LocalCategory.findSort(sortData), "排序", sortData, onChanged);
            addSingleRowByFilter(context, root, LocalCategory.findYear(sortData), "年代", sortData, onChanged);
            addScoreRow(context, root, sortData, onChanged);
        }
    }

    // ---------------- 行构建 ----------------

    private static View addRow(Context context, LinearLayout root, String title,
                               ArrayList<String> labels, ArrayList<String> values,
                               Collection<String> selectedLabels, final Picker picker) {
        View line = LayoutInflater.from(context).inflate(R.layout.item_grid_filter, root, false);
        TextView name = line.findViewById(R.id.filterName);
        name.setText(title);
        TvRecyclerView rv = line.findViewById(R.id.mFilterKv);
        rv.setHasFixedSize(true);
        rv.setLayoutManager(new V7LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false));
        final GridFilterKVAdapter adapter = new GridFilterKVAdapter();
        rv.setAdapter(adapter);
        adapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter a, View view, int position) {
                // v3.1.2：记录当前选中位置与焦点子项，刷新高亮后按原位置恢复，连续多选不抢焦点
                final int selectedPos = rv.getSelectedPosition();
                final View focused = rv.getFocusedChild() != null ? rv.getFocusedChild()
                        : (view != null && view.hasFocus() ? view : null);
                picker.onPick(position, adapter, rv);
                rv.post(new Runnable() {
                    @Override
                    public void run() {
                        if (selectedPos >= 0 && selectedPos < adapter.getData().size()) {
                            rv.setSelectedPosition(selectedPos);
                        }
                        if (focused != null && focused.hasFocus()) return;
                        if (focused != null) focused.requestFocus();
                    }
                });
            }
        });
        adapter.setNewData(labels);
        adapter.setSelected(selectedLabels);
        root.addView(line);
        return line;
    }

    private static void addSingleRowByFilter(Context context, LinearLayout root, MovieSort.SortFilter row,
                                              String fallbackTitle, MovieSort.SortData sortData, Runnable onChanged) {
        if (row == null || row.values == null || row.values.isEmpty()) return;
        addSingleRow(context, root, TextUtils.isEmpty(row.name) ? fallbackTitle : row.name,
                row, sortData, onChanged);
    }

    private static void addSingleRow(Context context, LinearLayout root, String title,
                                     final MovieSort.SortFilter row, final MovieSort.SortData sortData,
                                     final Runnable onChanged) {
        final String key = row.key;
        final ArrayList<String> labels = new ArrayList<>(row.values.keySet());
        final ArrayList<String> values = new ArrayList<>(row.values.values());
        addRow(context, root, TextUtils.isEmpty(title) ? "筛选" : title, labels, values,
                selectedLabels(sortData, row), new Picker() {
                    @Override
                    public void onPick(int position, GridFilterKVAdapter adapter, TvRecyclerView rv) {
                        if (position < 0 || position >= values.size()) return;
                        String pick = values.get(position) == null ? "" : values.get(position);
                        if (sortData.filterSelect == null) sortData.filterSelect = new HashMap<>();
                        String cur = sortData.filterSelect.get(key);
                        if (TextUtils.isEmpty(pick)) {
                            // 「全部/不限」= 取消该行筛选
                            sortData.filterSelect.remove(key);
                        } else if (cur != null && cur.equals(pick)) {
                            // 单选行再点已选项 = 取消
                            sortData.filterSelect.remove(key);
                        } else {
                            sortData.filterSelect.put(key, pick);
                        }
                        adapter.setSelectedKeepFocus(selectedLabels(sortData, row), rv);
                        if (onChanged != null) onChanged.run();
                    }
                });
    }

    private static void addGenreRow(Context context, LinearLayout root, String title, final int genreChannel,
                                    final MovieSort.SortData sortData, final Runnable onChanged) {
        final String[] table = TmdbGenreZh.table(genreChannel);
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<String> values = new ArrayList<>();
        for (String g : table) {
            labels.add(g);
            values.add(g);
        }
        addRow(context, root, title, labels, values,
                TmdbGenreZh.names(genreChannel, sortData.pinGenreMask), new Picker() {
                    @Override
                    public void onPick(int position, GridFilterKVAdapter adapter, TvRecyclerView rv) {
                        if (position < 0 || position >= table.length) return;
                        // 多选 AND：位图异或（再点=取消）
                        sortData.pinGenreMask = sortData.pinGenreMask ^ (1 << position);
                        adapter.setSelectedKeepFocus(TmdbGenreZh.names(genreChannel, sortData.pinGenreMask), rv);
                        if (onChanged != null) onChanged.run();
                    }
                });
    }

    private static void addScoreRow(Context context, LinearLayout root, final MovieSort.SortData sortData,
                                    final Runnable onChanged) {
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<String> values = new ArrayList<>();
        for (int i = 0; i < FilterMaps.SCORE_LABELS.length; i++) {
            labels.add(FilterMaps.SCORE_LABELS[i]);
            values.add(String.valueOf(FilterMaps.SCORE_BITS[i]));
        }
        addRow(context, root, "评分（可多选）", labels, values,
                FilterMaps.scoreLabelsFor(sortData.pinScoreMask), new Picker() {
                    @Override
                    public void onPick(int position, GridFilterKVAdapter adapter, TvRecyclerView rv) {
                        if (position < 0 || position >= FilterMaps.SCORE_BITS.length) return;
                        if (position == 0) {
                            // 「不限」清空其它区间并互斥
                            sortData.pinScoreMask = 0;
                        } else {
                            sortData.pinScoreMask = sortData.pinScoreMask ^ FilterMaps.SCORE_BITS[position];
                        }
                        adapter.setSelectedKeepFocus(FilterMaps.scoreLabelsFor(sortData.pinScoreMask), rv);
                        if (onChanged != null) onChanged.run();
                    }
                });
    }

    private static void addPlatformRow(Context context, LinearLayout root, final MovieSort.SortFilter row,
                                       final MovieSort.SortData sortData) {
        if (row == null || row.values == null || row.values.isEmpty()) return;
        final ArrayList<String> labels = new ArrayList<>(row.values.keySet());
        final ArrayList<String> values = new ArrayList<>(row.values.values());
        addRow(context, root, "平台（暂不生效）", labels, values, selectedLabels(sortData, row),
                new Picker() {
                    @Override
                    public void onPick(int position, GridFilterKVAdapter adapter, TvRecyclerView rv) {
                        // 原行保留但点击不生效、不过滤
                        Toast.makeText(context, "平台筛选暂不生效", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    // ---------------- 高亮 ----------------

    private static List<String> selectedLabels(MovieSort.SortData sortData, MovieSort.SortFilter row) {
        ArrayList<String> out = new ArrayList<>();
        if (sortData == null || row == null || row.values == null || sortData.filterSelect == null) return out;
        String cur = sortData.filterSelect.get(row.key);
        if (TextUtils.isEmpty(cur)) return out;
        for (Map.Entry<String, String> e : row.values.entrySet()) {
            String v = e.getValue() == null ? "" : e.getValue();
            if (cur.equals(v) && e.getKey() != null) out.add(e.getKey());
        }
        return out;
    }
}
