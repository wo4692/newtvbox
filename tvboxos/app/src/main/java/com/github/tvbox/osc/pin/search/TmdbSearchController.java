package com.github.tvbox.osc.pin.search;

import android.app.Activity;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.person.PersonEntry;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.ui.activity.FastSearchActivity;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.HistoryHelper;
import com.github.tvbox.osc.util.SeasonTitle;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

/**
 * v3.1.8 TMDB 直搜共用控制器（{@code FastSearchActivity} 整页 / {@code SearchActivity} 原地模式）：
 * <ul>
 *   <li>结果页 = 垂直行列表：首行搜索摘要单独一行；上半「影人」分区（标题 + 一行头像卡，图片下只写人名）；
 *   下半「影视」分区（标题 + 每行 7 张海报）；整页上下滚动；</li>
 *   <li>方向键：行内左右移动，首列/末列表边界吞掉不跳走；上下按行/列对齐移动，影人 ↔ 影视分区准确切换；</li>
 *   <li>唯一结果直达：仅 1 部影视且无影人、标题与搜索词匹配时，不展示结果列表，直接打开影片简介，
 *   并在详情页启动成功后关闭搜索页（{@link WorkEntry#openFromTmdbResult(android.content.Context,
 *   TmdbVideoItem, String, Runnable)}）；</li>
 *   <li>空态 / 加载 / 失败 / 重试 / 历史记录等行为沿用既有逻辑。</li>
 * </ul>
 */
public final class TmdbSearchController implements TmdbSearchAdapter.Listener {

    /** 搜索摘要中搜索词最大展示字符数（超出截断，保证统计信息在同一行内可见）。 */
    private static final int QUERY_MAX_CHARS = 16;
    /** 跨行聚焦未挂载时的最大重试次数。 */
    private static final int FOCUS_RETRY = 3;

    private Activity activity;
    private View root;

    private TextView tvEmpty;
    private TextView btnBack;
    private TextView btnRetry;
    private ProgressBar pbLoading;
    private TvRecyclerView rvResult;

    private TmdbSearchAdapter adapter;

    private boolean bound;
    private boolean destroyed;
    private int seq;
    private String lastQuery = "";
    private boolean hasResult;
    /** FastSearchActivity 传入的退出动作（关闭搜索页）；原地搜索模式为 null。 */
    private Runnable onExitBack;

    public void bind(final Activity a, final View resultRoot, final Runnable onExitBack) {
        unbindViews();
        this.activity = a;
        this.destroyed = false;
        this.seq = 0;
        this.lastQuery = "";
        this.hasResult = false;
        this.root = resultRoot;
        this.onExitBack = onExitBack;
        this.bound = a != null && resultRoot != null;
        if (!bound) return;

        tvEmpty = resultRoot.findViewById(R.id.tvTmdbEmpty);
        btnBack = resultRoot.findViewById(R.id.btnTmdbBack);
        btnRetry = resultRoot.findViewById(R.id.btnTmdbRetry);
        pbLoading = resultRoot.findViewById(R.id.pbTmdbLoading);
        rvResult = resultRoot.findViewById(R.id.rvTmdbResult);

        if (rvResult != null) {
            rvResult.setHasFixedSize(false);
            rvResult.setLayoutManager(new V7LinearLayoutManager(a, V7LinearLayoutManager.VERTICAL, false));
            adapter = new TmdbSearchAdapter(this);
            rvResult.setAdapter(adapter);
        }

        if (btnBack != null) {
            btnBack.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    FastClickCheckUtil.check(v);
                    if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                    if (onExitBack != null) onExitBack.run();
                    else activity.onBackPressed();
                }
            });
        }

        if (btnRetry != null) {
            btnRetry.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    FastClickCheckUtil.check(v);
                    if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                    String q = lastQuery;
                    if (TextUtils.isEmpty(q)) return;
                    startSearch(q, false);
                }
            });
        }

        if (tvEmpty != null) tvEmpty.setVisibility(View.GONE);
        if (btnBack != null) btnBack.setVisibility(View.GONE);
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
    }

    /** 发起一次 TMDB 直搜：trim 后空串忽略；纯标点/emoji（norm 为空）前置拦截；写搜索历史。 */
    public void search(String rawQuery) {
        if (!bound || destroyed) return;
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (TextUtils.isEmpty(query)) return;
        if (PinText.norm(query).isEmpty()) {
            Toast.makeText(activity, "请输入有效关键词", Toast.LENGTH_SHORT).show();
            return;
        }
        startSearch(query, true);
    }

    private void startSearch(final String query, boolean writeHistory) {
        String prev = lastQuery;
        final int mySeq = ++seq;
        lastQuery = query;
        hasResult = false;
        if (!TextUtils.isEmpty(prev) && !prev.equals(query)) {
            TmdbSearchRepository.cancel(prev);
        }
        if (writeHistory) {
            try {
                HistoryHelper.setSearchHistory(query);
            } catch (Throwable ignored) {
            }
        }
        renderLoading(query);
        TmdbSearchRepository.searchAsync(query, new TmdbSearchRepository.Callback() {
            @Override
            public void onResult(TmdbSearchResult result, PinException error) {
                if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                if (mySeq != seq || !bound) return;
                if (error != null || result == null) {
                    hasResult = false;
                    renderError(query, TmdbSearchRepository.friendlyMessage(error),
                            TmdbClient.available());
                    return;
                }
                hasResult = !result.isEmpty();
                renderResult(query, result);
            }
        });
    }

    /** 取消在途结果（seq++ 丢弃旧响应，并取消仓库在途请求）。 */
    public void cancel() {
        seq++;
        TmdbSearchRepository.cancel(lastQuery);
    }

    /** 是否已有可用结果（非空结果页）。 */
    public boolean hasResults() {
        return hasResult;
    }

    /** 回到初始空态（原地模式「清空」按钮）：取消在途请求、清空结果与状态文案。 */
    public void reset() {
        if (!bound || destroyed) return;
        seq++;
        TmdbSearchRepository.cancel(lastQuery);
        lastQuery = "";
        hasResult = false;
        if (adapter != null) adapter.setNewData(new ArrayList<TmdbSearchAdapter.Row>());
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        if (btnBack != null) btnBack.setVisibility(View.GONE);
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
    }

    /** 解绑视图并屏蔽在途回调，Activity onDestroy 调用。 */
    public void destroy() {
        destroyed = true;
        seq++;
        TmdbSearchRepository.cancel(lastQuery);
        unbindViews();
        activity = null;
    }

    /** 解绑旧视图与适配器（重复 bind / destroy 时清理，防止旧列表残留或回调操作已销毁视图）。 */
    private void unbindViews() {
        if (rvResult != null) {
            try {
                rvResult.setAdapter(null);
            } catch (Throwable ignored) {
            }
        }
        adapter = null;
        rvResult = null;
        tvEmpty = null;
        btnBack = null;
        btnRetry = null;
        pbLoading = null;
        root = null;
        onExitBack = null;
        bound = false;
        hasResult = false;
    }

    // ---------------- 渲染 ----------------

    private void renderLoading(String query) {
        if (!bound) return;
        if (adapter != null) {
            List<TmdbSearchAdapter.Row> rows = new ArrayList<TmdbSearchAdapter.Row>();
            rows.add(TmdbSearchAdapter.Row.header("搜索“" + shortQuery(query) + "” · 正在搜索…"));
            adapter.setNewData(rows);
        }
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        showBackButton(false);
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        if (pbLoading != null) pbLoading.setVisibility(View.VISIBLE);
    }

    private void renderResult(String query, TmdbSearchResult result) {
        if (!bound) return;
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        showBackButton(false);

        if (result == null || result.isEmpty()) {
            if (adapter != null) {
                List<TmdbSearchAdapter.Row> rows = new ArrayList<TmdbSearchAdapter.Row>();
                rows.add(TmdbSearchAdapter.Row.header("搜索“" + shortQuery(query) + "”"));
                adapter.setNewData(rows);
            }
            if (tvEmpty != null) {
                tvEmpty.setText("未找到“" + query + "”相关影人或影视");
                tvEmpty.setVisibility(View.VISIBLE);
            }
            showBackButton(true);
            return;
        }

        // v3.1.8：只有 1 部影视、没有影人，且标题与搜索词匹配 → 不显示结果列表，直接进影片简介
        final TmdbVideoItem only = directOpenVideo(query, result);
        if (only != null && activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            String from = activity instanceof FastSearchActivity
                    ? WorkEntry.FROM_FAST_SEARCH : WorkEntry.FROM_SEARCH;
            if (onExitBack != null) {
                // 整页搜索：页面随后会关闭，不渲染单卡片结果，避免跳转前闪一下多余列表
                if (adapter != null) {
                    List<TmdbSearchAdapter.Row> rows = new ArrayList<TmdbSearchAdapter.Row>();
                    rows.add(TmdbSearchAdapter.Row.header("搜索“" + shortQuery(query) + "” · 正在打开…"));
                    adapter.setNewData(rows);
                }
                if (tvEmpty != null) tvEmpty.setVisibility(View.GONE);
            } else {
                // 原地搜索模式页面不会关闭，先渲染列表，详情页返回后仍可看到结果
                renderList(query, result);
            }
            // 详情页启动成功后由 onExitBack 关闭搜索页（先 finish 会导致 WorkEntry 的 activityAlive 检查失败）
            WorkEntry.openFromTmdbResult(activity, only, from, onExitBack);
            return;
        }
        renderList(query, result);
    }

    private void renderList(String query, TmdbSearchResult result) {
        int movieCount = result.movies == null ? 0 : result.movies.size();
        int tvCount = result.tvs == null ? 0 : result.tvs.size();
        String header = "搜索“" + shortQuery(query) + "” · 影人 " + result.personCount()
                + " · 电影 " + movieCount + " · 剧集 " + tvCount;
        List<TmdbSearchAdapter.Row> rows =
                TmdbSearchAdapter.buildRows(header, result.persons, result.videos);
        if (adapter != null) adapter.setNewData(rows);
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        showBackButton(false);
        focusDefaultResult();
    }

    private void renderError(String query, final String message, boolean allowRetry) {
        if (!bound) return;
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        if (adapter != null) {
            List<TmdbSearchAdapter.Row> rows = new ArrayList<TmdbSearchAdapter.Row>();
            rows.add(TmdbSearchAdapter.Row.header("搜索“" + shortQuery(query) + "”"));
            adapter.setNewData(rows);
        }
        if (tvEmpty != null) {
            tvEmpty.setText(TextUtils.isEmpty(message) ? "搜索失败，请稍后重试" : message);
            tvEmpty.setVisibility(View.VISIBLE);
        }
        if (btnRetry != null) {
            if (allowRetry) {
                btnRetry.setVisibility(View.VISIBLE);
                btnRetry.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || !bound || btnRetry == null) return;
                        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                        if (focusInResult()) return;
                        btnRetry.requestFocus();
                    }
                });
            } else {
                // G3：未配置凭据重试必然再失败，只保留可读提示，不显示重试按钮
                btnRetry.setVisibility(View.GONE);
            }
        }
        showBackButton(!allowRetry);
    }

    /** 空态 / 失败态显示「返回」按钮并聚焦；结果态隐藏并清焦点，避免抢结果默认焦点。 */
    private void showBackButton(boolean show) {
        if (btnBack == null) return;
        boolean visible = show && onExitBack != null;
        if (!visible) {
            btnBack.clearFocus();
            btnBack.setVisibility(View.GONE);
            return;
        }
        btnBack.setVisibility(View.VISIBLE);
        btnBack.post(new Runnable() {
            @Override
            public void run() {
                if (!canFocusDefault() || btnBack == null || btnBack.getVisibility() != View.VISIBLE) return;
                btnBack.requestFocus();
            }
        });
    }

    /** 搜索词展示裁剪：过长时截断，保证同一行内统计数字可见。 */
    private static String shortQuery(String query) {
        String q = query == null ? "" : query.trim();
        if (q.length() <= QUERY_MAX_CHARS) return q;
        return q.substring(0, QUERY_MAX_CHARS) + "…";
    }

    /**
     * 唯一结果直达判定：无影人 + 恰好 1 部影视 + 归一化标题与搜索词互相包含（防空搜索误跳）。
     *
     * @return 可直达的影视条目；不满足返回 null
     */
    private static TmdbVideoItem directOpenVideo(String query, TmdbSearchResult result) {
        if (result == null) return null;
        if (result.persons != null && !result.persons.isEmpty()) return null;
        if (result.videos == null || result.videos.size() != 1) return null;
        TmdbVideoItem v = result.videos.get(0);
        if (v == null) return null;
        // v3.1.18：带季查询走季号匹配——有独立季条目时要求季号+基名一致；
        // 基名回退的无季条目（result.usedBaseFallback）只有 tv 才允许直达（交付总监裁决①）。
        if (SeasonTitle.queryHasSeason(query)) {
            boolean matched = SeasonTitle.matchesTmdb(query, v.title, true)
                    || SeasonTitle.matchesTmdb(query, v.originalTitle, true);
            if (!matched) return null;
            boolean marked = SeasonTitle.parseCandidate(v.title, true).hasSeason
                    || SeasonTitle.parseCandidate(v.originalTitle, true).hasSeason;
            if (!marked && !v.isTv()) return null;
            return v;
        }
        String q = FilterEngine.normalizeTitle(query);
        if (q.isEmpty()) return null;
        return (titleMatches(q, v.title) || titleMatches(q, v.originalTitle)) ? v : null;
    }

    private static boolean titleMatches(String qNorm, String rawTitle) {
        String t = FilterEngine.normalizeTitle(rawTitle);
        if (t.isEmpty()) return false;
        if (t.equals(qNorm)) return true;
        return t.length() >= 2 && (t.contains(qNorm) || qNorm.contains(t));
    }

    // ---------------- 卡片回调 ----------------

    @Override
    public void onPersonClick(TmdbPerson.Item person) {
        if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (person == null || person.id <= 0) return;
        PersonEntry.open(activity, person.id, person.pickName());
    }

    @Override
    public void onVideoClick(TmdbVideoItem video) {
        if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (video == null) return;
        String from = activity instanceof FastSearchActivity
                ? WorkEntry.FROM_FAST_SEARCH : WorkEntry.FROM_SEARCH;
        WorkEntry.openFromTmdbResult(activity, video, from);
    }

    @Override
    public boolean onCardKey(View card, int keyCode, KeyEvent event, int column, boolean personCard, int rowCount) {
        if (!bound || destroyed || activity == null || adapter == null || rvResult == null || card == null) return false;
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) return false;
        int rowPos;
        try {
            rowPos = rowPositionOf(card);
        } catch (Throwable ignored) {
            // 按键回调整体兜底：任何异常都不能让按键分发失败把搜索页带崩
            return false;
        }
        if (rowPos < 0) return false;

        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                // 行首向左吞掉，避免焦点跳离本区
                return column <= 0;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                // 行尾向右吞掉
                return column >= rowCount - 1;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (personCard) return true;
                int firstVideo = adapter.firstVideoRowPosition();
                if (rowPos == firstVideo) {
                    int personPos = adapter.personRowPosition();
                    if (personPos >= 0) {
                        // 从影视区回到影人区时先对齐列表顶部，保证「影人」分区标题与搜索摘要一起回到屏幕
                        scrollToRowWithHeaders(personPos);
                        focusRowCell(personPos, column);
                    }
                    return true;
                }
                focusRowCell(rowPos - 1, column);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (personCard) {
                    int firstVideoRow = adapter.firstVideoRowPosition();
                    if (firstVideoRow >= 0) focusRowCell(firstVideoRow, column);
                    return true;
                }
                int next = rowPos + 1;
                if (next < adapter.getItemCount()
                        && adapter.getData().get(next).type == TmdbSearchAdapter.TYPE_VIDEO_ROW) {
                    focusRowCell(next, column);
                }
                return true;
            default:
                return false;
        }
    }

    /** 从卡片向上找到所属行 item 在适配器中的位置。 */
    private int rowPositionOf(View card) {
        if (rvResult == null || card == null) return -1;
        View cur = card;
        for (int depth = 0; depth < 4 && cur != null; depth++) {
            // 只有 RecyclerView 的直接子项（行容器）才持有 RecyclerView.LayoutParams；
            // 对卡片/槽位直接调 getChildAdapterPosition 会因 LayoutParams 类型不符抛 ClassCastException（v3.1.8 回归）
            if (cur.getParent() == rvResult) {
                int pos = rvResult.getChildAdapterPosition(cur);
                return (pos != RecyclerView.NO_POSITION && pos >= 0) ? pos : -1;
            }
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return -1;
    }

    // ---------------- 焦点 ----------------

    /** 结果落地且结果区当前无焦点时补默认焦点：影人行第一张，无影人则影视第一行第一张。 */
    private void focusDefaultResult() {
        if (root == null || rvResult == null || adapter == null) return;
        final int firstRow = adapter.firstFocusableRowPosition();
        if (firstRow < 0) return;
        root.post(new Runnable() {
            @Override
            public void run() {
                if (!canFocusDefault()) return;
                if (focusInResult()) return;
                if (tryFocusInRow(firstRow, 0)) return;
                focusRowCell(firstRow, 0);
            }
        });
    }

    /** 聚焦指定行的指定列卡片：未挂载时先 scrollToPosition 再 post 重试（最多 FOCUS_RETRY 次）。 */
    private void focusRowCell(final int rowPos, final int column) {
        focusRowCell(rowPos, column, 0);
    }

    private void focusRowCell(final int rowPos, final int column, final int attempt) {
        if (!bound || destroyed || rvResult == null || adapter == null) return;
        if (rowPos < 0 || rowPos >= adapter.getItemCount()) return;
        if (tryFocusInRow(rowPos, column)) return;
        if (attempt >= FOCUS_RETRY) return;
        scrollToRowWithHeaders(rowPos);
        rvResult.post(new Runnable() {
            @Override
            public void run() {
                if (!canFocusDefault()) return;
                focusRowCell(rowPos, column, attempt + 1);
            }
        });
    }

    /** 滚动到目标行；目标在影人区时对齐列表顶部，避免「影人」分区标题被顶出屏幕。 */
    private void scrollToRowWithHeaders(int rowPos) {
        if (rvResult == null || adapter == null || rowPos < 0) return;
        int firstVideo = adapter.firstVideoRowPosition();
        if (firstVideo > 0 && rowPos < firstVideo) {
            if (rvResult.getLayoutManager() instanceof LinearLayoutManager) {
                ((LinearLayoutManager) rvResult.getLayoutManager()).scrollToPositionWithOffset(0, 0);
            } else {
                rvResult.scrollToPosition(0);
            }
        } else {
            rvResult.scrollToPosition(rowPos);
        }
    }

    /** 在已挂载的行 item 中聚焦第 column 列卡片；该列无卡（最后一行不足 7 张）时回退到左侧最近一张。 */
    private boolean tryFocusInRow(int rowPos, int column) {
        if (rvResult == null || rvResult.getAdapter() == null) return false;
        if (rowPos < 0 || rowPos >= rvResult.getAdapter().getItemCount()) return false;
        RecyclerView.ViewHolder vh = rvResult.findViewHolderForAdapterPosition(rowPos);
        if (vh == null) return false;
        View rowView = vh.itemView;
        if (!(rowView instanceof ViewGroup)) return false;
        ViewGroup slots = (ViewGroup) rowView;
        int n = slots.getChildCount();
        if (n <= 0) return false;
        int start = Math.min(Math.max(column, 0), n - 1);
        for (int i = start; i >= 0; i--) {
            View slot = slots.getChildAt(i);
            if (!(slot instanceof ViewGroup)) continue;
            ViewGroup slotGroup = (ViewGroup) slot;
            if (slotGroup.getChildCount() <= 0) continue;
            View card = slotGroup.getChildAt(0);
            if (card != null && card.getVisibility() == View.VISIBLE && card.requestFocus()) return true;
        }
        return false;
    }

    private boolean canFocusDefault() {
        if (destroyed || !bound) return false;
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    /** 当前焦点是否已在结果列表内；是则不抢用户焦点。 */
    private boolean focusInResult() {
        View focus = activity == null ? null : activity.getCurrentFocus();
        if (focus == null || root == null) return false;
        View cur = focus;
        while (cur != null) {
            if (cur == root) return true;
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return false;
    }
}
