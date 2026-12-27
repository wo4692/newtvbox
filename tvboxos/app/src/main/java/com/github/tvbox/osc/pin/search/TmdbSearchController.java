package com.github.tvbox.osc.pin.search;

import android.app.Activity;
import android.text.TextUtils;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.person.PersonEntry;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.pin.person.TmdbPersonAdapter;
import com.github.tvbox.osc.ui.activity.FastSearchActivity;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HistoryHelper;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;

/**
 * v3.1.4 TMDB 直搜共用控制器：{@code FastSearchActivity}（整页）与
 * {@code SearchActivity}（{@code FAST_SEARCH_MODE=false} 原地模式）复用同一套渲染/交互。
 *
 * <p>约束：</p>
 * <ul>
 *   <li>只走 {@link TmdbSearchRepository}（单次 {@code /search/multi} + 内存 LRU + 30 天磁盘缓存），
 *   永不回退旧全源搜索（不触达 SourceViewModel / JsLoader / OkGo search）；</li>
 *   <li>每次 {@link #search(String)} 先递增 seq，旧请求回投直接丢弃；{@link #destroy()} 递增 seq
 *   并解绑视图，防止 Activity 泄漏；</li>
 *   <li>结果区自上而下：影人横条 → 影视 4 列网格；默认焦点只在结果区当前无焦点时补齐
 *   （有影人 → 影人首项，否则影视首项；失败 → 重试按钮）；</li>
 *   <li>卡片点击：影视 → {@link WorkEntry#openFromTmdbResult}，影人 → {@link PersonEntry#open}。</li>
 * </ul>
 */
public final class TmdbSearchController {

    private Activity activity;
    private View root;

    private View llPersons;
    private View llVideos;
    private TextView tvHeader;
    private TextView tvPersonHeader;
    private TextView tvVideoHeader;
    private TextView tvEmpty;
    private TextView btnRetry;
    private ProgressBar pbLoading;
    private TvRecyclerView rvPersons;
    private TvRecyclerView rvVideos;

    private TmdbPersonAdapter personAdapter;
    private TmdbSearchVideoAdapter videoAdapter;

    private boolean bound;
    private boolean destroyed;
    private int seq;
    private String lastQuery = "";
    private boolean hasResult;

    /**
     * 绑定结果区视图（{@code view_tmdb_search_result} 根布局）。
     * {@code onExitBack} 保留调用签名兼容（返回键由 Activity 自行处理，控制器不再使用）。
     */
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

        llPersons = resultRoot.findViewById(R.id.llTmdbPersons);
        llVideos = resultRoot.findViewById(R.id.llTmdbVideos);
        tvHeader = resultRoot.findViewById(R.id.tvTmdbHeader);
        tvPersonHeader = resultRoot.findViewById(R.id.tvTmdbPersonHeader);
        tvVideoHeader = resultRoot.findViewById(R.id.tvTmdbVideoHeader);
        tvEmpty = resultRoot.findViewById(R.id.tvTmdbEmpty);
        btnRetry = resultRoot.findViewById(R.id.btnTmdbRetry);
        pbLoading = resultRoot.findViewById(R.id.pbTmdbLoading);
        rvPersons = resultRoot.findViewById(R.id.rvTmdbPersons);
        rvVideos = resultRoot.findViewById(R.id.rvTmdbVideos);

        if (tvPersonHeader != null) tvPersonHeader.setText("影人");
        if (tvVideoHeader != null) tvVideoHeader.setText("影视");

        if (rvPersons != null) {
            rvPersons.setHasFixedSize(true);
            rvPersons.setLayoutManager(new V7LinearLayoutManager(a, 0, false));
            personAdapter = new TmdbPersonAdapter();
            rvPersons.setAdapter(personAdapter);
            personAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
                @Override
                public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                    FastClickCheckUtil.check(view);
                    if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                    if (personAdapter == null || position < 0 || position >= personAdapter.getData().size()) return;
                    TmdbPerson.Item person = personAdapter.getData().get(position);
                    if (person == null) return;
                    PersonEntry.open(activity, person.id, person.pickName());
                }
            });
        }

        if (rvVideos != null) {
            rvVideos.setHasFixedSize(true);
            rvVideos.setLayoutManager(new V7GridLayoutManager(a, 4));
            videoAdapter = new TmdbSearchVideoAdapter();
            rvVideos.setAdapter(videoAdapter);
            videoAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
                @Override
                public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                    FastClickCheckUtil.check(view);
                    if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                    if (videoAdapter == null || position < 0 || position >= videoAdapter.getData().size()) return;
                    TmdbVideoItem video = videoAdapter.getData().get(position);
                    if (video == null) return;
                    String from = activity instanceof FastSearchActivity
                            ? WorkEntry.FROM_FAST_SEARCH : WorkEntry.FROM_SEARCH;
                    WorkEntry.openFromTmdbResult(activity, video, from);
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
                    // 重试：不重复写历史
                    startSearch(q, false);
                }
            });
        }

        applyFocusChain(false, false);
        if (llPersons != null) llPersons.setVisibility(View.GONE);
        if (llVideos != null) llVideos.setVisibility(View.GONE);
        if (tvEmpty != null) tvEmpty.setVisibility(View.GONE);
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
    }

    /** 发起一次 TMDB 直搜：trim 后空串忽略；纯标点/emoji（norm 为空）前置拦截；写搜索历史。 */
    public void search(String rawQuery) {
        if (!bound || destroyed) return;
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (TextUtils.isEmpty(query)) return;
        // G6：纯标点/emoji 归一化后为空 → 不发请求、不写历史/缓存，提示有效关键词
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
        // 新关键词替换旧查询：取消旧查询在途请求，避免占住单线程搜索队列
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
                    // G3：未配置 TMDB 凭据（!available）时隐藏无意义的重试按钮
                    renderError(query, TmdbSearchRepository.friendlyMessage(error),
                            com.github.tvbox.osc.pin.tmdb.TmdbClient.available());
                    return;
                }
                hasResult = !result.isEmpty();
                // G8：只把 query 传给渲染，不改写内存 LRU 共享对象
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
        if (tvHeader != null) tvHeader.setText("");
        if (personAdapter != null) personAdapter.setNewData(new ArrayList<TmdbPerson.Item>());
        if (videoAdapter != null) videoAdapter.setNewData(new ArrayList<TmdbVideoItem>());
        if (llPersons != null) llPersons.setVisibility(View.GONE);
        if (llVideos != null) llVideos.setVisibility(View.GONE);
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        applyFocusChain(false, false);
    }

    /** 解绑视图并屏蔽在途回调，Activity onDestroy 调用。 */
    public void destroy() {
        destroyed = true;
        seq++;
        TmdbSearchRepository.cancel(lastQuery);
        unbindViews();
        activity = null;
    }

    // ---------------- 渲染 ----------------

    private void renderLoading(String query) {
        if (!bound) return;
        if (tvHeader != null) tvHeader.setText("搜索“" + query + "” · 正在搜索…");
        if (personAdapter != null) personAdapter.setNewData(new ArrayList<TmdbPerson.Item>());
        if (videoAdapter != null) videoAdapter.setNewData(new ArrayList<TmdbVideoItem>());
        if (llPersons != null) llPersons.setVisibility(View.GONE);
        if (llVideos != null) llVideos.setVisibility(View.GONE);
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        if (pbLoading != null) pbLoading.setVisibility(View.VISIBLE);
        applyFocusChain(false, false);
    }

    private void renderResult(String query, TmdbSearchResult result) {
        if (!bound) return;
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);

        if (result == null || result.isEmpty()) {
            if (personAdapter != null) personAdapter.setNewData(new ArrayList<TmdbPerson.Item>());
            if (videoAdapter != null) videoAdapter.setNewData(new ArrayList<TmdbVideoItem>());
            if (llPersons != null) llPersons.setVisibility(View.GONE);
            if (llVideos != null) llVideos.setVisibility(View.GONE);
            if (tvHeader != null) tvHeader.setText("搜索“" + query + "”");
            if (tvEmpty != null) {
                tvEmpty.setText("未找到“" + query + "”相关影人或影视");
                tvEmpty.setVisibility(View.VISIBLE);
            }
            applyFocusChain(false, false);
            return;
        }

        boolean hasPersons = result.persons != null && !result.persons.isEmpty();
        boolean hasVideos = result.videos != null && !result.videos.isEmpty();
        int movieCount = result.movies == null ? 0 : result.movies.size();
        int tvCount = result.tvs == null ? 0 : result.tvs.size();
        if (tvHeader != null) {
            tvHeader.setText("搜索“" + query + "” · 影人 " + result.personCount()
                    + " · 电影 " + movieCount + " · 剧集 " + tvCount);
        }
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        if (personAdapter != null) {
            personAdapter.setNewData(hasPersons
                    ? new ArrayList<TmdbPerson.Item>(result.persons)
                    : new ArrayList<TmdbPerson.Item>());
        }
        if (videoAdapter != null) {
            videoAdapter.setNewData(hasVideos
                    ? new ArrayList<TmdbVideoItem>(result.videos)
                    : new ArrayList<TmdbVideoItem>());
        }
        if (llPersons != null) llPersons.setVisibility(hasPersons ? View.VISIBLE : View.GONE);
        if (llVideos != null) llVideos.setVisibility(hasVideos ? View.VISIBLE : View.GONE);
        applyFocusChain(hasPersons, hasVideos);
        focusDefaultResult(hasPersons, hasVideos);
    }

    private void renderError(String query, final String message, boolean allowRetry) {
        if (!bound) return;
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        if (personAdapter != null) personAdapter.setNewData(new ArrayList<TmdbPerson.Item>());
        if (videoAdapter != null) videoAdapter.setNewData(new ArrayList<TmdbVideoItem>());
        if (llPersons != null) llPersons.setVisibility(View.GONE);
        if (llVideos != null) llVideos.setVisibility(View.GONE);
        if (tvHeader != null) tvHeader.setText("搜索“" + query + "”");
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
                // G3：未配置凭据重试必然再失败，只保留可读提示（请在设置中填写），不显示重试按钮
                btnRetry.setVisibility(View.GONE);
            }
        }
        applyFocusChain(false, false);
    }

    // ---------------- 焦点 ----------------

    /**
     * 影人横条 ↔ 影视网格 的纵向焦点链；无影人/无影视时清空对应方向（QA O-CTRL-314-01 统一口径），
     * 避免焦点掉出页面或链到不可见区块。
     */
    private void applyFocusChain(boolean hasPersons, boolean hasVideos) {
        if (root == null) return;
        if (rvPersons != null) {
            rvPersons.setNextFocusDownId(hasPersons && hasVideos ? R.id.rvTmdbVideos : View.NO_ID);
            rvPersons.setNextFocusUpId(View.NO_ID);
        }
        if (llPersons != null) {
            llPersons.setNextFocusDownId(hasPersons && hasVideos ? R.id.rvTmdbVideos : View.NO_ID);
        }
        if (rvVideos != null) {
            rvVideos.setNextFocusUpId(hasVideos && hasPersons ? R.id.rvTmdbPersons : View.NO_ID);
        }
        if (llVideos != null) {
            llVideos.setNextFocusUpId(hasVideos && hasPersons ? R.id.rvTmdbPersons : View.NO_ID);
        }
    }

    /**
     * 结果落地且结果区当前无焦点时补默认焦点：有影人 → 影人首项；否则影视首项。
     * 审查 I4：用 {@code findViewHolderForAdapterPosition(0)} + {@code setSelection(0)} 聚焦首卡片，
     * 不把焦点落到 TvRecyclerView 容器自身；首次 post 列表尚未布局时再 post 一次重试。
     */
    private void focusDefaultResult(final boolean hasPersons, final boolean hasVideos) {
        if (root == null) return;
        root.post(new Runnable() {
            @Override
            public void run() {
                if (!canFocusDefault()) return;
                if (focusInResult()) return;
                TvRecyclerView target = hasPersons ? rvPersons : (hasVideos ? rvVideos : null);
                if (target == null) return;
                if (focusFirstItem(target)) return;
                target.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!canFocusDefault()) return;
                        if (focusInResult()) return;
                        TvRecyclerView t2 = hasPersons ? rvPersons : (hasVideos ? rvVideos : null);
                        if (t2 != null) focusFirstItem(t2);
                    }
                });
            }
        });
    }

    private boolean canFocusDefault() {
        if (destroyed || !bound) return false;
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    /** 当前焦点是否已在结果区（root 自身或其子项）内；是则不抢用户焦点。 */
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

    private static boolean focusFirstItem(final TvRecyclerView rv) {
        if (rv == null || rv.getAdapter() == null || rv.getAdapter().getItemCount() <= 0) return false;
        rv.setSelectedPosition(0);
        RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(0);
        View child = vh == null ? null : vh.itemView;
        if (child != null && child.requestFocus()) return true;
        // TvRecyclerView.setSelection 会触发其聚焦首个子项逻辑；返回 false 交由调用方重试，
        // 不调用 rv.requestFocus() 以免把焦点落在容器自身（审查 I4）。
        try {
            rv.setSelection(0);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void unbindViews() {
        if (rvPersons != null) rvPersons.setAdapter(null);
        if (rvVideos != null) rvVideos.setAdapter(null);
        personAdapter = null;
        videoAdapter = null;
        rvPersons = null;
        rvVideos = null;
        llPersons = null;
        llVideos = null;
        tvHeader = null;
        tvPersonHeader = null;
        tvVideoHeader = null;
        tvEmpty = null;
        btnRetry = null;
        pbLoading = null;
        root = null;
        bound = false;
        hasResult = false;
    }
}
