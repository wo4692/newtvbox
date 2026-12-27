package com.github.tvbox.osc.pin.search;

import android.app.Activity;
import android.text.TextUtils;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.person.PersonEntry;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.ui.activity.FastSearchActivity;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HistoryHelper;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;

import java.util.ArrayList;
import java.util.List;

/**
 * v3.1.6 TMDB 直搜共用控制器：{@code FastSearchActivity}（整页）与
 * {@code SearchActivity}（{@code FAST_SEARCH_MODE=false} 原地模式）复用同一套渲染/交互。
 *
 * <p>v3.1.6 改版要点（针对遥控器反馈）：</p>
 * <ul>
 *   <li>影人 + 影视合并为<b>单个 7 列网格列表</b>（{@link TmdbSearchAdapter}），搜索摘要与
 *   「影人 / 影视」分区标题作为占满整行的普通列表项，随整页一起滚动；</li>
 *   <li>方向键在同一个 GridLayoutManager 中移动：左右按列、上下按行，从影视第一行按上自然回到
 *   影人区，页面上移时内容整体上移，不再出现两个 RecyclerView 之间的跳焦/丢焦；</li>
 *   <li>影人头像与影视海报同尺寸（列宽满铺 × vs_240 高、2:3 竖版），影视海报左右间隔缩小到
 *   卡片内边距；分区标题与卡片之间有列表间距，焦点框不会盖住「影视」二字；</li>
 *   <li>分区标题作为列表项后，焦点框只存在卡片上，屏幕空态/加载/失败态与默认焦点逻辑保持不变。</li>
 * </ul>
 */
public final class TmdbSearchController {

    /** 搜索结果网格列数：1280 设计宽下每列约 171mm，卡片内海报约 159×239（2:3）。 */
    private static final int SPAN_COUNT = 7;

    private Activity activity;
    private View root;

    private TextView tvEmpty;
    private TextView btnRetry;
    private ProgressBar pbLoading;
    private TvRecyclerView rvResult;

    private TmdbSearchAdapter adapter;

    private boolean bound;
    private boolean destroyed;
    private int seq;
    private String lastQuery = "";
    private boolean hasResult;

    public void bind(final Activity a, final View resultRoot, final Runnable onExitBack) {
        unbindViews();
        this.activity = a;
        this.destroyed = false;
        this.seq = 0;
        this.lastQuery = "";
        this.hasResult = false;
        this.root = resultRoot;
        this.bound = a != null && resultRoot != null;
        if (!bound) return;

        tvEmpty = resultRoot.findViewById(R.id.tvTmdbEmpty);
        btnRetry = resultRoot.findViewById(R.id.btnTmdbRetry);
        pbLoading = resultRoot.findViewById(R.id.pbTmdbLoading);
        rvResult = resultRoot.findViewById(R.id.rvTmdbResult);

        if (rvResult != null) {
            rvResult.setHasFixedSize(true);
            GridLayoutManager glm = new V7GridLayoutManager(a, SPAN_COUNT);
            glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override
                public int getSpanSize(int position) {
                    if (adapter == null || position < 0 || position >= adapter.getData().size()) return 1;
                    int t = adapter.getData().get(position).getItemType();
                    return (t == TmdbSearchAdapter.TYPE_HEADER || t == TmdbSearchAdapter.TYPE_SECTION)
                            ? SPAN_COUNT : 1;
                }
            });
            rvResult.setLayoutManager(glm);
            adapter = new TmdbSearchAdapter();
            rvResult.setAdapter(adapter);
            adapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
                @Override
                public void onItemClick(BaseQuickAdapter a2, View view, int position) {
                    FastClickCheckUtil.check(view);
                    if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                    if (adapter == null || position < 0 || position >= adapter.getData().size()) return;
                    TmdbSearchAdapter.Row row = adapter.getData().get(position);
                    if (row == null) return;
                    if (row.type == TmdbSearchAdapter.TYPE_PERSON && row.person != null) {
                        PersonEntry.open(activity, row.person.id, row.person.pickName());
                    } else if (row.type == TmdbSearchAdapter.TYPE_VIDEO && row.video != null) {
                        String from = activity instanceof FastSearchActivity
                                ? WorkEntry.FROM_FAST_SEARCH : WorkEntry.FROM_SEARCH;
                        WorkEntry.openFromTmdbResult(activity, row.video, from);
                    }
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
        btnRetry = null;
        pbLoading = null;
        root = null;
        bound = false;
        hasResult = false;
    }

    // ---------------- 渲染 ----------------

    private void renderLoading(String query) {
        if (!bound) return;
        if (adapter != null) {
            List<TmdbSearchAdapter.Row> rows = new ArrayList<TmdbSearchAdapter.Row>();
            rows.add(TmdbSearchAdapter.Row.header("搜索“" + query + "” · 正在搜索…"));
            adapter.setNewData(rows);
        }
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        if (pbLoading != null) pbLoading.setVisibility(View.VISIBLE);
    }

    private void renderResult(String query, TmdbSearchResult result) {
        if (!bound) return;
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);

        if (result == null || result.isEmpty()) {
            if (adapter != null) {
                List<TmdbSearchAdapter.Row> rows = new ArrayList<TmdbSearchAdapter.Row>();
                rows.add(TmdbSearchAdapter.Row.header("搜索“" + query + "”"));
                adapter.setNewData(rows);
            }
            if (tvEmpty != null) {
                tvEmpty.setText("未找到“" + query + "”相关影人或影视");
                tvEmpty.setVisibility(View.VISIBLE);
            }
            return;
        }

        int movieCount = result.movies == null ? 0 : result.movies.size();
        int tvCount = result.tvs == null ? 0 : result.tvs.size();
        String header = "搜索“" + query + "” · 影人 " + result.personCount()
                + " · 电影 " + movieCount + " · 剧集 " + tvCount;
        List<TmdbSearchAdapter.Row> rows =
                TmdbSearchAdapter.buildRows(header, result.persons, result.videos);
        if (adapter != null) adapter.setNewData(rows);
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        focusDefaultResult();
    }

    private void renderError(String query, final String message, boolean allowRetry) {
        if (!bound) return;
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        if (adapter != null) {
            List<TmdbSearchAdapter.Row> rows = new ArrayList<TmdbSearchAdapter.Row>();
            rows.add(TmdbSearchAdapter.Row.header("搜索“" + query + "”"));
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
    }

    // ---------------- 焦点 ----------------

    /**
     * 结果落地且结果区当前无焦点时补默认焦点：定位到列表中第一个可聚焦卡片（影人第一项，
     * 无影人则影视第一项）。列表尚未完成布局时 post 一次重试。
     */
    private void focusDefaultResult() {
        if (root == null || rvResult == null || adapter == null) return;
        final int first = adapter.firstFocusablePosition();
        if (first < 0) return;
        root.post(new Runnable() {
            @Override
            public void run() {
                if (!canFocusDefault()) return;
                if (focusInResult()) return;
                if (focusItem(rvResult, first)) return;
                rvResult.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!canFocusDefault()) return;
                        if (focusInResult()) return;
                        int idx = adapter == null ? -1 : adapter.firstFocusablePosition();
                        if (idx >= 0) focusItem(rvResult, idx);
                    }
                });
            }
        });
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

    private static boolean focusItem(TvRecyclerView rv, int position) {
        if (rv == null || rv.getAdapter() == null || position < 0
                || position >= rv.getAdapter().getItemCount()) return false;
        rv.setSelectedPosition(position);
        RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(position);
        View child = vh == null ? null : vh.itemView;
        if (child != null && child.requestFocus()) return true;
        // TvRecyclerView.setSelection 会触发其聚焦子项逻辑；返回 false 交由调用方重试，
        // 不调用 rv.requestFocus() 以免把焦点落在容器自身。
        try {
            rv.setSelection(position);
        } catch (Throwable ignored) {
        }
        return false;
    }
}
