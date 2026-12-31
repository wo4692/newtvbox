package com.github.tvbox.osc.pin.search;

import android.app.Activity;
import android.content.Intent;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.person.PersonEntry;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.activity.FastSearchActivity;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HistoryHelper;
import com.github.tvbox.osc.util.SeasonTitle;
import com.github.tvbox.osc.util.focus.FocusAnchor;
import com.github.tvbox.osc.util.focus.FocusCoordinator;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v3.1.8 TMDB 直搜共用控制器（{@code FastSearchActivity} 整页 / {@code SearchActivity} 原地模式）：
 * <ul>
 *   <li>结果页 = 垂直行列表：首行搜索摘要单独一行；上半「影人」分区（标题 + 一行头像卡，图片下只写人名）；
 *   下半「影视」分区（标题 + 每行 7 张海报）；整页上下滚动；</li>
 *   <li>方向键：行内左右移动，首列/末列表边界吞掉不跳走；上下按行/列对齐移动，影人 ↔ 影视分区准确切换；</li>
 *   <li>v3.1.21：搜索页一律展示结果列表，由用户确认条目后再打开简介页（取消唯一结果直达）；</li>
 *   <li>空态 / 加载 / 失败 / 重试 / 历史记录等行为沿用既有逻辑。</li>
 * </ul>
 */
public final class TmdbSearchController implements TmdbSearchAdapter.Listener {

    /** 搜索摘要中搜索词最大展示字符数（超出截断，保证统计信息在同一行内可见）。 */
    private static final int QUERY_MAX_CHARS = 16;
    /** 跨行聚焦未挂载时的最大重试次数。 */
    private static final int FOCUS_RETRY = 3;

    /** v3.1.27 M1：按实际聚焦卡片的 tmdbId / person.id / sourceKey|vodId + #column 生成稳定回焦 key。 */
    private static final FocusAnchor.KeyExtractor SEARCH_KEY_EXTRACTOR =
            new FocusAnchor.KeyExtractor() {
                @Override
                public String keyOf(Object item, int position, View focusedView) {
                    if (!(item instanceof TmdbSearchAdapter.Row)) return null;
                    TmdbSearchAdapter.Row row = (TmdbSearchAdapter.Row) item;
                    int column = columnOf(focusedView);
                    String base = rowKeyAt(row, column >= 0 ? column : 0);
                    if (base == null) return null;
                    return column >= 0 ? base + "#" + column : base;
                }

                @Override
                public List<String> keysOf(Object item, int position) {
                    if (!(item instanceof TmdbSearchAdapter.Row)) return null;
                    TmdbSearchAdapter.Row row = (TmdbSearchAdapter.Row) item;
                    int size = 0;
                    if (row.type == TmdbSearchAdapter.TYPE_VIDEO_ROW && row.videos != null) {
                        size = row.videos.size();
                    } else if (row.type == TmdbSearchAdapter.TYPE_PERSON_ROW && row.persons != null) {
                        size = row.persons.size();
                    } else if (row.type == TmdbSearchAdapter.TYPE_SOURCE_ROW && row.sourceVideos != null) {
                        size = row.sourceVideos.size();
                    }
                    List<String> keys = new ArrayList<String>();
                    for (int i = 0; i < size; i++) {
                        String key = rowKeyAt(row, i);
                        if (key != null) keys.add(key);
                    }
                    return keys.isEmpty() ? null : keys;
                }
            };

    /** 行内第 index 张卡片的稳定 key（不取 row.*.get(0)）。 */
    private static String rowKeyAt(TmdbSearchAdapter.Row row, int index) {
        if (row == null || index < 0) return null;
        if (row.type == TmdbSearchAdapter.TYPE_VIDEO_ROW
                && row.videos != null && index < row.videos.size()) {
            TmdbVideoItem v = row.videos.get(index);
            return v == null ? null : "v:" + v.tmdbId + ":" + v.mediaType;
        }
        if (row.type == TmdbSearchAdapter.TYPE_PERSON_ROW
                && row.persons != null && index < row.persons.size()) {
            TmdbPerson.Item p = row.persons.get(index);
            return p == null ? null : "p:" + p.id;
        }
        if (row.type == TmdbSearchAdapter.TYPE_SOURCE_ROW
                && row.sourceVideos != null && index < row.sourceVideos.size()) {
            Movie.Video v = row.sourceVideos.get(index);
            return v == null ? null : "s:" + row.sourceKey + "|" + (v.id == null ? "" : v.id);
        }
        return null;
    }

    /** 从聚焦卡片向上找到 videoRowSlots / personRowSlots 的直接槽位下标。 */
    private static int columnOf(View focusedView) {
        if (focusedView == null) return -1;
        View cur = focusedView;
        ViewParent parent = cur.getParent();
        while (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            if (group.getId() == R.id.videoRowSlots || group.getId() == R.id.personRowSlots) {
                return group.indexOfChild(cur);
            }
            cur = group;
            parent = group.getParent();
        }
        return -1;
    }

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

    // ---------------- v3.1.19 原版源站搜索分区（兜底） ----------------
    /** 当前查询是否追加了「源站搜索」分区。 */
    private boolean legacyActive;
    /** v3.1.22：源站分区对应的查询词（用于带季空态文案）。 */
    private String legacyQuery = "";
    /** v3.1.30：源站分区是否按「影人命中 · 主演/导演匹配」口径过滤并展示。 */
    private boolean legacyPersonQuery;
    /** 源站分区是否已结束（全部源返回 / 总超时）。 */
    private boolean legacyDone;
    private boolean legacyTimedOut;
    private int legacyDoneCount;
    private int legacyTotal;
    /** 源站结果：sourceKey → 该源条目（插入顺序即展示顺序）。 */
    private final LinkedHashMap<String, List<Movie.Video>> legacyBuckets =
            new LinkedHashMap<>();
    /** TMDB 部分的行（源站分区行在其后追加）。 */
    private List<TmdbSearchAdapter.Row> baseRows = new ArrayList<TmdbSearchAdapter.Row>();
    private LegacySourceSearchController legacy;
    /** 源站搜索代际号（旧回调一律丢弃）。 */
    private int legacySeq;
    /** 上一次渲染是否是 TMDB 失败态（用于源站分区结束后的空态判断）。 */
    private boolean lastRenderError;
    /** v3.1.19：源站分区“补默认焦点”是否已尝试过（只尝试一次，之后绝不抢焦点）。 */
    private boolean sourceFocusTried;

    public void bind(final Activity a, final View resultRoot, final Runnable onExitBack) {
        unbindViews();
        this.activity = a;
        this.destroyed = false;
        this.seq = 0;
        this.lastQuery = "";
        this.hasResult = false;
        this.lastRenderError = false;
        this.sourceFocusTried = false;
        resetLegacyState();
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
            FocusAnchor.setKeyExtractor(adapter, SEARCH_KEY_EXTRACTOR);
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
        lastRenderError = false;
        // v3.1.19：新搜索重置源站分区一次性焦点标记，并取消上一轮源站兜底搜索
        sourceFocusTried = false;
        resetLegacyState();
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
        // v3.1.19：同时在途的源站兜底搜索一并取消
        resetLegacyState();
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
        lastRenderError = false;
        sourceFocusTried = false;
        resetLegacyState();
        baseRows = new ArrayList<TmdbSearchAdapter.Row>();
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
        // v3.1.19：销毁时同时销毁源站兜底搜索（注销 EventBus + 丢弃迟到回调）
        resetLegacyState();
        baseRows = new ArrayList<TmdbSearchAdapter.Row>();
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
        baseRows = new ArrayList<TmdbSearchAdapter.Row>();
        baseRows.add(TmdbSearchAdapter.Row.header("搜索“" + shortQuery(query) + "” · 正在搜索…"));
        legacyActive = false;
        renderRows();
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
        lastRenderError = false;
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        if (btnRetry != null) btnRetry.setVisibility(View.GONE);
        showBackButton(false);

        boolean hasVideos = result != null && result.videos != null && !result.videos.isEmpty();
        // v3.1.19：带季查询 或 TMDB 影视结果为空 → 追加「源站搜索」分区（原版逐源搜索兜底）
        boolean needLegacy = SeasonTitle.queryHasSeason(query) || !hasVideos;
        // v3.1.30：命中影人且无影视结果 = 人名场景，源站分区按片名/主演/导演相关性守门并标注
        boolean personQuery = result != null && result.personCount() > 0 && !hasVideos;

        if (result == null || result.isEmpty()) {
            baseRows = new ArrayList<TmdbSearchAdapter.Row>();
            baseRows.add(TmdbSearchAdapter.Row.header("搜索“" + shortQuery(query) + "”"));
            resetLegacyBuckets();
            legacyActive = needLegacy;
            renderRows();
            if (needLegacy) {
                // v3.1.19：源站分区在跑时不显示「未找到…」遮住分区（空态交由分区状态行 + 结束后的空态）
                if (tvEmpty != null) {
                    tvEmpty.setText("");
                    tvEmpty.setVisibility(View.GONE);
                }
                startLegacy(query, personQuery);
            } else if (tvEmpty != null) {
                tvEmpty.setText("未找到“" + query + "”相关影人或影视");
                tvEmpty.setVisibility(View.VISIBLE);
            }
            showBackButton(true);
            return;
        }

        // v3.1.21：搜索页一律展示结果列表，用户确认后再进简介页（取消唯一结果直达）
        resetLegacyBuckets();
        legacyActive = needLegacy;
        renderList(query, result);
        if (needLegacy) startLegacy(query, personQuery);
    }

    private void renderList(String query, TmdbSearchResult result) {
        int movieCount = result.movies == null ? 0 : result.movies.size();
        int tvCount = result.tvs == null ? 0 : result.tvs.size();
        String header = "搜索“" + shortQuery(query) + "” · 影人 " + result.personCount()
                + " · 电影 " + movieCount + " · 剧集 " + tvCount;
        baseRows = TmdbSearchAdapter.buildRows(header, result.persons, result.videos);
        renderRows();
        if (tvEmpty != null) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
        }
        showBackButton(false);
        focusDefaultResult();
    }

    private void renderError(String query, final String message, boolean allowRetry) {
        if (!bound) return;
        lastRenderError = true;
        if (pbLoading != null) pbLoading.setVisibility(View.GONE);
        baseRows = new ArrayList<TmdbSearchAdapter.Row>();
        boolean seasonQuery = SeasonTitle.queryHasSeason(query);
        if (seasonQuery) {
            // v3.1.19：TMDB 失败（如无凭据）时带季查询仍要有原版源站搜索兜底：
            // 失败原因并入摘要行，不显示全屏空态（否则遮住源站分区）
            String msg = TextUtils.isEmpty(message) ? "搜索失败，请稍后重试" : message;
            baseRows.add(TmdbSearchAdapter.Row.header("搜索“" + shortQuery(query) + "” · " + msg));
            resetLegacyBuckets();
            legacyActive = true;
            renderRows();
            if (tvEmpty != null) {
                tvEmpty.setText("");
                tvEmpty.setVisibility(View.GONE);
            }
            startLegacy(query, false);
        } else {
            baseRows.add(TmdbSearchAdapter.Row.header("搜索“" + shortQuery(query) + "”"));
            legacyActive = false;
            renderRows();
            if (tvEmpty != null) {
                tvEmpty.setText(TextUtils.isEmpty(message) ? "搜索失败，请稍后重试" : message);
                tvEmpty.setVisibility(View.VISIBLE);
            }
        }
        if (btnRetry != null) {
            if (allowRetry) {
                btnRetry.setVisibility(View.VISIBLE);
                // v3.1.19 N4：带季失败会追加源站分区，重试按钮不再强抢焦点；
                // 设置上下键都指向结果列表，保证遥控器下键能到达源站分区结果
                if (seasonQuery) {
                    btnRetry.setNextFocusDownId(R.id.rvTmdbResult);
                    btnRetry.setNextFocusUpId(R.id.rvTmdbResult);
                } else {
                    btnRetry.setNextFocusDownId(View.NO_ID);
                    btnRetry.setNextFocusUpId(View.NO_ID);
                }
                btnRetry.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || !bound || btnRetry == null) return;
                        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                        if (focusInResult()) return;
                        // 带季失败：优先把焦点交给结果列表（源站分区落地后就在列表里），列表不可聚焦才落重试按钮
                        if (seasonQuery && rvResult != null && rvResult.requestFocus()) return;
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

    // ---------------- v3.1.19 原版源站搜索分区 ----------------

    /**
     * v3.1.19 M1：全量渲染（只在 TMDB 基础行变化时调用：加载态 / 结果 / 失败 / 直达）。
     * 源站分区的后续变化一律走 {@link #renderLegacyTail()} 的增量更新，避免整表重绑与海报重载。
     */
    private void renderRows() {
        if (adapter == null) return;
        captureResultAnchor();
        List<TmdbSearchAdapter.Row> rows = new ArrayList<TmdbSearchAdapter.Row>(baseRows);
        rows.addAll(buildLegacyTailRows());
        adapter.setNewData(rows);
        FocusCoordinator.restoreAnchor(rvResult);
    }

    /** 全量重绑前记锚点，避免异步源站分区回调把焦点冲掉。 */
    private void captureResultAnchor() {
        if (rvResult == null || adapter == null) return;
        View focused = rvResult.findFocus();
        int pos = focused == null ? -1 : FocusAnchor.positionOf(rvResult, focused);
        String key = null;
        if (pos >= 0 && pos < adapter.getItemCount()) {
            try {
                key = SEARCH_KEY_EXTRACTOR.keyOf(
                        adapter.getItem(pos), pos, focused);
            } catch (Throwable ignored) {
            }
        }
        FocusCoordinator.rememberAnchor(rvResult, pos, key, rvResult.hasFocus());
    }

    /**
     * 构建源站分区行：状态行 + 各源卡片行（每 7 张一行）。{@code legacyActive=false} 时返回空表。
     */
    private List<TmdbSearchAdapter.Row> buildLegacyTailRows() {
        List<TmdbSearchAdapter.Row> tail = new ArrayList<TmdbSearchAdapter.Row>();
        if (!legacyActive) return tail;
        tail.add(TmdbSearchAdapter.Row.sourceStatus(legacyStatusText()));
        for (Map.Entry<String, List<Movie.Video>> e : legacyBuckets.entrySet()) {
            List<Movie.Video> list = e.getValue();
            if (list == null || list.isEmpty()) continue;
            List<Movie.Video> chunk = new ArrayList<Movie.Video>();
            for (Movie.Video v : list) {
                if (v == null) continue;
                chunk.add(v);
                if (chunk.size() == TmdbSearchAdapter.ROW_COLUMNS) {
                    tail.add(TmdbSearchAdapter.Row.sourceRow(new ArrayList<Movie.Video>(chunk), e.getKey()));
                    chunk.clear();
                }
            }
            if (!chunk.isEmpty()) {
                tail.add(TmdbSearchAdapter.Row.sourceRow(new ArrayList<Movie.Video>(chunk), e.getKey()));
            }
        }
        return tail;
    }

    /**
     * v3.1.19 M1：源站分区增量更新（每次源回调 / 进度回调只动变化的行）。
     *
     * <p>基础行（{@code baseRows}）与 adapter 当前数据的前段按对象同一性对齐；未对齐（首次/基础行已换）
     * 时退回一次全量渲染。之后：内容变化用 {@code notifyItemChanged}，新增行用
     * {@code notifyItemRangeInserted}，多余行用 {@code notifyItemRangeRemoved}——
     * 已聚焦卡片不会被整表重绑，焦点与焦点恢复逻辑不再被误判为“结果区无焦点”。</p>
     */
    private void renderLegacyTail() {
        if (adapter == null) return;
        List<TmdbSearchAdapter.Row> data = adapter.getData();
        int baseCount = baseRows.size();
        if (!tailAligned(data, baseCount)) {
            renderRows();
            return;
        }
        List<TmdbSearchAdapter.Row> tail = buildLegacyTailRows();
        int curTail = data.size() - baseCount;
        int common = Math.min(curTail, tail.size());
        for (int i = 0; i < common; i++) {
            TmdbSearchAdapter.Row oldRow = data.get(baseCount + i);
            TmdbSearchAdapter.Row newRow = tail.get(i);
            if (!sameRow(oldRow, newRow)) {
                data.set(baseCount + i, newRow);
                adapter.notifyItemChanged(baseCount + i);
            }
        }
        if (tail.size() > curTail) {
            for (int i = curTail; i < tail.size(); i++) {
                data.add(tail.get(i));
            }
            adapter.notifyItemRangeInserted(baseCount + curTail, tail.size() - curTail);
        } else if (tail.size() < curTail) {
            for (int i = curTail - 1; i >= tail.size(); i--) {
                data.remove(baseCount + i);
            }
            adapter.notifyItemRangeRemoved(baseCount + tail.size(), curTail - tail.size());
        }
    }

    /** adapter 当前数据是否以 {@link #baseRows} 开头（按对象同一性，避免误判）。 */
    private boolean tailAligned(List<TmdbSearchAdapter.Row> data, int baseCount) {
        if (data == null || data.size() < baseCount) return false;
        for (int i = 0; i < baseCount; i++) {
            if (data.get(i) != baseRows.get(i)) return false;
        }
        return true;
    }

    /** 两行是否等价（类型 + 文案 + 源 key + 源站条目 id 序列）。 */
    private static boolean sameRow(TmdbSearchAdapter.Row a, TmdbSearchAdapter.Row b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a.type != b.type) return false;
        if (!TextUtils.equals(a.text, b.text)) return false;
        if (!TextUtils.equals(a.sourceKey, b.sourceKey)) return false;
        if (a.type == TmdbSearchAdapter.TYPE_SOURCE_ROW) {
            List<Movie.Video> la = a.sourceVideos;
            List<Movie.Video> lb = b.sourceVideos;
            int na = la == null ? 0 : la.size();
            int nb = lb == null ? 0 : lb.size();
            if (na != nb) return false;
            for (int i = 0; i < na; i++) {
                Movie.Video va = la.get(i);
                Movie.Video vb = lb.get(i);
                String ia = va == null || va.id == null ? "" : va.id;
                String ib = vb == null || vb.id == null ? "" : vb.id;
                if (!TextUtils.equals(ia, ib)) return false;
            }
            return true;
        }
        return true;
    }

    /** 源站分区状态行文案：搜索中 / 已找到 K 条 / 暂无结果；人名场景标注「按主演匹配」。 */
    private String legacyStatusText() {
        int count = legacyItemCount();
        String prefix = legacyPersonQuery ? "源站搜索 · 按主演匹配" : "源站搜索";
        if (!legacyDone) {
            String text = prefix + " · 搜索中 " + legacyDoneCount + "/" + legacyTotal + " 源";
            if (count > 0) text += " · 已找到 " + count + " 条";
            return text;
        }
        if (count <= 0) {
            // v3.1.22-FIX：仅全部源正常完成（有源、未超时、0 命中）才断言「暂无此季」
            if (SeasonTitle.queryHasSeason(legacyQuery) && legacyTotal > 0 && !legacyTimedOut) {
                return "源站搜索 · 暂无此季";
            }
            return legacyTimedOut ? prefix + " · 暂无结果（搜索超时）" : prefix + " · 暂无结果";
        }
        return prefix + " · 已找到 " + count + " 条" + (legacyTimedOut ? "（部分源超时）" : "");
    }

    private int legacyItemCount() {
        int count = 0;
        for (List<Movie.Video> list : legacyBuckets.values()) {
            if (list != null) count += list.size();
        }
        return count;
    }

    private void resetLegacyBuckets() {
        legacyBuckets.clear();
        legacyDone = false;
        legacyTimedOut = false;
        legacyDoneCount = 0;
        legacyTotal = 0;
    }

    /** 取消并清空源站兜底搜索（新搜索 / 取消 / 销毁 / 重试时调用）。 */
    private void resetLegacyState() {
        legacySeq++;
        if (legacy != null) {
            try {
                legacy.destroy();
            } catch (Throwable ignored) {
            }
            legacy = null;
        }
        legacyActive = false;
        legacyQuery = "";
        legacyPersonQuery = false;
        resetLegacyBuckets();
    }

    /** 启动原版源站搜索（逐源兜底，仅可见源；{@code personQuery} 控制主演/导演相关性放行）。 */
    private void startLegacy(final String query, final boolean personQuery) {
        if (legacy != null) {
            try {
                legacy.destroy();
            } catch (Throwable ignored) {
            }
            legacy = null;
        }
        final int myLegacySeq = ++legacySeq;
        this.legacyQuery = query == null ? "" : query;
        this.legacyPersonQuery = personQuery;
        legacy = new LegacySourceSearchController();
        legacy.start(activity, query, new LegacySourceSearchController.Callback() {
            @Override
            public void onItems(List<Movie.Video> items, String sourceKey, boolean done) {
                if (destroyed || !bound || myLegacySeq != legacySeq || TextUtils.isEmpty(sourceKey)) return;
                legacyBuckets.put(sourceKey, items == null
                        ? new ArrayList<Movie.Video>() : new ArrayList<Movie.Video>(items));
                // v3.1.19 M1：增量更新源站分区（不整表重绑）
                renderLegacyTail();
                // v3.1.19：源站结果落地且结果区当前完全没有焦点时补默认焦点（整个搜索只尝试一次）
                maybeFocusFirstSourceRow();
            }

            @Override
            public void onProgress(int done, int total) {
                if (destroyed || !bound || myLegacySeq != legacySeq) return;
                legacyDoneCount = done;
                legacyTotal = total;
                renderLegacyTail();
            }

            @Override
            public void onDone(boolean timedOut) {
                if (destroyed || !bound || myLegacySeq != legacySeq) return;
                legacyDone = true;
                legacyTimedOut = timedOut;
                renderLegacyTail();
                showEmptyAfterLegacyIfNeeded(query);
            }
        }, personQuery);
    }

    /**
     * 源站分区结束后仍无任何结果时的空态：仅当 TMDB 结果本身为空（不是失败态）且源站一条都没有时显示「未找到…」；
     * 否则保持列表可见，绝不让全屏空态遮住分区。
     */
    private void showEmptyAfterLegacyIfNeeded(String query) {
        if (tvEmpty == null) return;
        if (lastRenderError) return;
        boolean hasVideoRows = false;
        for (TmdbSearchAdapter.Row row : baseRows) {
            if (row != null && row.type == TmdbSearchAdapter.TYPE_VIDEO_ROW) {
                hasVideoRows = true;
                break;
            }
        }
        if (hasVideoRows || legacyItemCount() > 0) {
            tvEmpty.setText("");
            tvEmpty.setVisibility(View.GONE);
            return;
        }
        // v3.1.22-FIX：仅带季查询在有源、全部正常完成且未超时仍全空时 → 「暂无此季」
        boolean seasonNoResult = legacyDone && !legacyTimedOut && legacyTotal > 0
                && SeasonTitle.queryHasSeason(query) && legacyItemCount() == 0;
        tvEmpty.setText(seasonNoResult ? "暂无此季"
                : ("未找到“" + query + "”相关影人或影视"));
        tvEmpty.setVisibility(View.VISIBLE);
    }

    /**
     * v3.1.19：结果区当前完全没有焦点时，把默认焦点交给第一个源站卡片行
     * （TMDB 结果为空但源站有结果的场景；结果区内已有焦点绝不抢）。
     *
     * <p>v3.1.19 M1：改为<b>一次性</b>（{@link #sourceFocusTried}）——只在整个搜索的首次源站行落地时
     * 判断一次；之后无论回调多少次都不再抢焦点，避免遥控器焦点被打断。</p>
     */
    private void maybeFocusFirstSourceRow() {
        if (sourceFocusTried) return;
        if (!canFocusDefault() || adapter == null || rvResult == null) return;
        if (focusInResult()) {
            sourceFocusTried = true;
            return;
        }
        int pos = adapter.firstSourceRowPosition();
        if (pos < 0) return;
        sourceFocusTried = true;
        focusRowCell(pos, 0);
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

    /**
     * v3.1.19：原版源站搜索卡片点击 —— 直接用 {@code sourceKey + id} 打开原版
     * {@code DetailActivity}（<b>不经过</b> WorkDetailActivity），并带「不自动播放」标记。
     */
    @Override
    public void onSourceClick(Movie.Video video, String sourceKey) {
        if (destroyed || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (video == null) return;
        String key = TextUtils.isEmpty(sourceKey) ? (video.sourceKey == null ? "" : video.sourceKey) : sourceKey;
        if (TextUtils.isEmpty(key) || TextUtils.isEmpty(video.id)) {
            Toast.makeText(activity, "该片源条目无效", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(activity, DetailActivity.class);
        intent.putExtra("id", video.id);
        intent.putExtra("sourceKey", key);
        intent.putExtra("title", video.name == null ? "" : video.name);
        if (!TextUtils.isEmpty(video.pic)) intent.putExtra("picture", video.pic);
        // v3.1.26 M5：仅传 video.year（>0），不传 canonTmdbId → 保持 ty: 规范键与简介页一致，不额外制造分裂
        if (video.year > 0) intent.putExtra(DetailActivity.EXTRA_CANON_YEAR, video.year);
        String ch = com.github.tvbox.osc.pin.PinText.channelFromType(video.type);
        String mediaType = com.github.tvbox.osc.pin.meta.WorkMeta.mediaTypeOfWorkType(ch);
        if (!TextUtils.isEmpty(mediaType)) {
            intent.putExtra(DetailActivity.EXTRA_CANON_MEDIA_TYPE, mediaType);
        }
        // v3.1.19：源站搜索结果进原版详情页同样不自动播放任何一集
        intent.putExtra(DetailActivity.EXTRA_STAY_DETAIL, true);
        activity.startActivity(intent);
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
                // v3.1.19：上键回上一个「卡片行」（影人行 / 影视行 / 源站卡片行均可），
                // 顶行无上一行时吞掉（v3.1.11 焦点不可回退）
                int prev = prevCardRow(rowPos);
                if (prev < 0) return true;
                if (rowTypeAt(prev) == TmdbSearchAdapter.TYPE_PERSON_ROW) {
                    // 从影视区/源站区回到影人区时先对齐列表顶部，保证「影人」分区标题与搜索摘要一起回到屏幕
                    scrollToRowWithHeaders(prev);
                }
                focusRowCell(prev, column);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                // v3.1.19：下键到下一个卡片行（影人 → 影视 → 源站卡片行）；末行吞掉不回退
                int next = nextCardRow(rowPos);
                if (next >= 0) focusRowCell(next, column);
                return true;
            default:
                return false;
        }
    }

    /** 指定行位置的行类型（越界返回 -1）。 */
    private int rowTypeAt(int rowPos) {
        if (adapter == null) return -1;
        List<TmdbSearchAdapter.Row> data = adapter.getData();
        if (rowPos < 0 || rowPos >= data.size()) return -1;
        return data.get(rowPos).type;
    }

    /** 卡片行：影人行 / 影视行 / 源站卡片行（其余行不可聚焦）。 */
    private static boolean isCardRow(int type) {
        return type == TmdbSearchAdapter.TYPE_PERSON_ROW
                || type == TmdbSearchAdapter.TYPE_VIDEO_ROW
                || type == TmdbSearchAdapter.TYPE_SOURCE_ROW;
    }

    /** 下一个卡片行位置（无则 -1）。 */
    private int nextCardRow(int from) {
        if (adapter == null) return -1;
        List<TmdbSearchAdapter.Row> data = adapter.getData();
        for (int i = from + 1; i < data.size(); i++) {
            if (isCardRow(data.get(i).type)) return i;
        }
        return -1;
    }

    /** 上一个卡片行位置（无则 -1）。 */
    private int prevCardRow(int from) {
        if (adapter == null) return -1;
        List<TmdbSearchAdapter.Row> data = adapter.getData();
        for (int i = from - 1; i >= 0; i--) {
            if (isCardRow(data.get(i).type)) return i;
        }
        return -1;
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
