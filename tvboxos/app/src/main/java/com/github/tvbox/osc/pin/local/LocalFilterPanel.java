package com.github.tvbox.osc.pin.local;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.ui.adapter.GridFilterKVAdapter;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
        // 幂等补齐默认筛选行（接管瞬间已执行，此处兜底保证面板与查询口径一致）
        LocalCategory.ensureDefaultRows(sortData, pinCat);
        root.removeAllViews();

        if (pinCat == LocalCategory.TV) {
            // 1) 类型（原「类型」行：不限 / 电视剧 / 综艺）→ channelMask
            MovieSort.SortFilter typeRow = LocalCategory.findType(sortData);
            if (typeRow != null && !TextUtils.isEmpty(typeRow.key)
                    && typeRow.values != null && !typeRow.values.isEmpty()) {
                addSingleRow(context, root, TextUtils.isEmpty(typeRow.name) ? "类型" : typeRow.name,
                        typeRow, sortData, onChanged);
            }
            // 2) 题材（TMDB 剧集 16 官方题材，多选 AND；替代原「电视剧形式 + 综艺形式」）
            addGenreRow(context, root, "题材（可多选）", 1, sortData, onChanged);
            // 3~5) 地区 / 排序 / 年代
            addSingleRowByFilter(context, root, LocalCategory.findArea(sortData), "地区", sortData, onChanged);
            addSingleRowByFilter(context, root, LocalCategory.findSort(sortData), "排序", sortData, onChanged);
            addYearRows(context, root, LocalCategory.findYear(sortData), sortData, onChanged);
            // 6) 平台（原行保留，但点击不生效、不过滤）
            addPlatformRow(context, root, LocalCategory.findPlatform(sortData), sortData);
            // 7) 评分（多选并集）
            addScoreRow(context, root, sortData, onChanged);
        } else {
            // 电影：类型（TMDB 19 位）→ 地区 → 排序 → 年代 → 评分
            addGenreRow(context, root, "类型（可多选）", 0, sortData, onChanged);
            addSingleRowByFilter(context, root, LocalCategory.findArea(sortData), "地区", sortData, onChanged);
            addSingleRowByFilter(context, root, LocalCategory.findSort(sortData), "排序", sortData, onChanged);
            addYearRows(context, root, LocalCategory.findYear(sortData), sortData, onChanged);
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
        // v3.1.3：遥控器/鼠标两步确认由适配器统一判定，确认回调内只改状态并局部刷新选中态/焦点
        adapter.setOnConfirmListener(new GridFilterKVAdapter.OnConfirmListener() {
            @Override
            public void onConfirm(int position) {
                picker.onPick(position, adapter, rv);
            }
        });
        adapter.setNewData(labels);
        adapter.setSelected(selectedLabels);
        root.addView(line);
        return line;
    }

    private static void addSingleRowByFilter(Context context, LinearLayout root, MovieSort.SortFilter row,
                                              String fallbackTitle, MovieSort.SortData sortData, Runnable onChanged) {
        if (row == null || TextUtils.isEmpty(row.key) || row.values == null || row.values.isEmpty()) return;
        addSingleRow(context, root, TextUtils.isEmpty(row.name) ? fallbackTitle : row.name,
                row, sortData, onChanged);
    }

    private static void addSingleRow(Context context, LinearLayout root, String title,
                                     final MovieSort.SortFilter row, final MovieSort.SortData sortData,
                                     final Runnable onChanged) {
        if (TextUtils.isEmpty(row.key)) return;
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

    /**
     * v3.1.21：年代区间行（≤2 项，按点击序存 {@code filterMultiSelect[row.key]}）：
     * <ul>
     *   <li>点已选项 = 取消；选「全部/不限」= 清空；</li>
     *   <li>已选 2 项时再选第 3 项 = 取代第 2 项（认为第二个选错）；</li>
     *   <li>1 项为单年/单年代，2 项按年份取 min(min)/max(max) 合并为连续区间。</li>
     * </ul>
     */
    private static View addYearRangeRow(Context context, LinearLayout root,
                                        final MovieSort.SortFilter row,
                                        final MovieSort.SortData sortData,
                                        final Runnable afterPick,
                                        final Runnable onChanged) {
        if (row == null || TextUtils.isEmpty(row.key) || row.values == null || row.values.isEmpty()) return null;
        final String key = row.key;
        final ArrayList<String> labels = new ArrayList<>(row.values.keySet());
        final ArrayList<String> values = new ArrayList<>(row.values.values());
        return addRow(context, root, TextUtils.isEmpty(row.name) ? "年代" : row.name, labels, values,
                selectedYearLabels(row, sortData), new Picker() {
                    @Override
                    public void onPick(int position, GridFilterKVAdapter adapter, TvRecyclerView rv) {
                        if (position < 0 || position >= values.size()) return;
                        String pick = values.get(position) == null ? "" : values.get(position);
                        if (sortData.filterMultiSelect == null) sortData.filterMultiSelect = new HashMap<>();
                        ArrayList<String> cur = sortData.filterMultiSelect.get(key);
                        if (cur == null) {
                            cur = new ArrayList<>();
                            sortData.filterMultiSelect.put(key, cur);
                        }
                        if (TextUtils.isEmpty(pick) || FilterMaps.isAllLabel(pick)) {
                            sortData.filterMultiSelect.remove(key);
                        } else if (isEarlierOption(row, pick)) {
                            // v3.1.21-FIX：「更早」是开放下界（min=-1），与任何具体年代互斥，选中即独占
                            cur.clear();
                            cur.add(pick);
                        } else if (!cur.isEmpty() && isEarlierOption(row, cur.get(0))) {
                            // 已有「更早」再选具体年代 → 替换第 1 项
                            cur.clear();
                            cur.add(pick);
                        } else if (cur.contains(pick)) {
                            cur.remove(pick);
                            if (cur.isEmpty()) sortData.filterMultiSelect.remove(key);
                        } else if (cur.size() >= 2) {
                            // 第三个年代取代第二个年代（第二个视为选错）
                            cur.set(1, pick);
                        } else {
                            cur.add(pick);
                        }
                        // 年代区间状态统一由 filterMultiSelect 承载，清掉旧单选值避免串扰
                        if (sortData.filterSelect != null) sortData.filterSelect.remove(key);
                        adapter.setSelectedKeepFocus(selectedYearLabels(row, sortData), rv);
                        if (afterPick != null) afterPick.run();
                        if (onChanged != null) onChanged.run();
                    }
                });
    }

    /** 「更早 / 1970年前」开放下界选项（value 或 label 任一命中即视为更早）。 */
    private static boolean isEarlierOption(MovieSort.SortFilter row, String value) {
        if (TextUtils.isEmpty(value)) return false;
        if (value.contains("更早") || value.contains("1970年前")) return true;
        String label = LocalFilterBuilder.labelOf(row, value);
        return !TextUtils.isEmpty(label) && (label.contains("更早") || label.contains("1970年前"));
    }

    /** 年代行高亮文案：兼容由旧单选 filterSelect 迁移过来的初始值。 */
    private static List<String> selectedYearLabels(MovieSort.SortFilter row, MovieSort.SortData sortData) {
        ArrayList<String> out = new ArrayList<>();
        if (sortData == null || row == null || row.key == null) return out;
        ArrayList<String> selected = sortData.filterMultiSelect == null
                ? null : sortData.filterMultiSelect.get(row.key);
        if (selected == null && sortData.filterSelect != null) {
            String legacy = sortData.filterSelect.get(row.key);
            if (!TextUtils.isEmpty(legacy)) {
                selected = new ArrayList<>();
                selected.add(legacy);
            }
        }
        if (selected == null) return out;
        for (String v : selected) {
            String label = LocalFilterBuilder.labelOf(row, v);
            if (TextUtils.isEmpty(label)) label = v;
            if (!TextUtils.isEmpty(label) && !out.contains(label)) out.add(label);
        }
        return out;
    }

    /**
     * 年代行 + 自定义起止年两行（常驻不动态显隐，稳定焦点链）。
     * 档位多选与自定义区间互斥：选档位清自定义起止键，选自定义值清档位多选/单选键；
     * 高亮通过 {@code setSelectedKeepFocus} 局部刷新，不重建行、不改两步确认适配器。
     */
    private static void addYearRows(Context context, LinearLayout root,
                                    final MovieSort.SortFilter yearRow,
                                    final MovieSort.SortData sortData,
                                    final Runnable onChanged) {
        final LinkedHashMap<String, String> customValues = FilterYears.customYearValues();
        final ArrayList<String> customLabels = new ArrayList<>(customValues.keySet());
        final ArrayList<String> customValuesList = new ArrayList<>(customValues.values());
        final String tierKey = yearRow == null ? "" : yearRow.key;
        final View[] tierLine = new View[1];
        final View[] startLine = new View[1];
        final View[] endLine = new View[1];

        final Runnable clearCustom = new Runnable() {
            @Override
            public void run() {
                if (sortData.filterSelect != null) {
                    sortData.filterSelect.remove(LocalFilterBuilder.YEAR_CUSTOM_START);
                    sortData.filterSelect.remove(LocalFilterBuilder.YEAR_CUSTOM_END);
                }
                refreshRowSelection(startLine[0], Collections.<String>emptyList(), null);
                refreshRowSelection(endLine[0], Collections.<String>emptyList(), null);
            }
        };
        final Runnable clearTier = new Runnable() {
            @Override
            public void run() {
                if (!TextUtils.isEmpty(tierKey)) {
                    if (sortData.filterMultiSelect != null) sortData.filterMultiSelect.remove(tierKey);
                    if (sortData.filterSelect != null) sortData.filterSelect.remove(tierKey);
                }
                refreshRowSelection(tierLine[0], Collections.<String>emptyList(), null);
            }
        };

        tierLine[0] = addYearRangeRow(context, root, yearRow, sortData, clearCustom, onChanged);
        startLine[0] = addCustomYearRow(context, root, "自定义起始年",
                LocalFilterBuilder.YEAR_CUSTOM_START, customLabels, customValuesList,
                sortData, clearTier, onChanged);
        endLine[0] = addCustomYearRow(context, root, "自定义结束年",
                LocalFilterBuilder.YEAR_CUSTOM_END, customLabels, customValuesList,
                sortData, clearTier, onChanged);
    }

    /** 自定义起止年单选行（「不限」→ 移除该键；再点已选项 = 取消）。 */
    private static View addCustomYearRow(Context context, LinearLayout root, String title,
                                         final String key, ArrayList<String> labels,
                                         final ArrayList<String> values,
                                         final MovieSort.SortData sortData,
                                         final Runnable afterPick,
                                         final Runnable onChanged) {
        return addRow(context, root, title, labels, values,
                selectedCustomLabel(sortData, key), new Picker() {
                    @Override
                    public void onPick(int position, GridFilterKVAdapter adapter, TvRecyclerView rv) {
                        if (position < 0 || position >= values.size()) return;
                        String pick = values.get(position) == null ? "" : values.get(position);
                        if (sortData.filterSelect == null) sortData.filterSelect = new HashMap<>();
                        String cur = sortData.filterSelect.get(key);
                        if (TextUtils.isEmpty(pick) || FilterMaps.isAllLabel(pick)) {
                            sortData.filterSelect.remove(key);
                        } else if (cur != null && cur.equals(pick)) {
                            sortData.filterSelect.remove(key);
                        } else {
                            sortData.filterSelect.put(key, pick);
                        }
                        adapter.setSelectedKeepFocus(selectedCustomLabel(sortData, key), rv);
                        if (afterPick != null) afterPick.run();
                        if (onChanged != null) onChanged.run();
                    }
                });
    }

    /** 自定义起止年高亮文案（values 即四位年份 label，选中值直接回显）。 */
    private static List<String> selectedCustomLabel(MovieSort.SortData sortData, String key) {
        ArrayList<String> out = new ArrayList<>();
        if (sortData == null || sortData.filterSelect == null) return out;
        String cur = sortData.filterSelect.get(key);
        if (!TextUtils.isEmpty(cur) && !FilterMaps.isAllLabel(cur)) out.add(cur);
        return out;
    }

    /** 互斥行的高亮联动：只做局部 notifyItemChanged，不传 rv 以免抢占当前焦点。 */
    private static void refreshRowSelection(View line, List<String> labels, TvRecyclerView focusedRv) {
        if (line == null) return;
        TvRecyclerView rv = line.findViewById(R.id.mFilterKv);
        if (rv == null || !(rv.getAdapter() instanceof GridFilterKVAdapter)) return;
        ((GridFilterKVAdapter) rv.getAdapter()).setSelectedKeepFocus(labels, focusedRv);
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
