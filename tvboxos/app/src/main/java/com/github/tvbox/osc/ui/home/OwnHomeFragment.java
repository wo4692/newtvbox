package com.github.tvbox.osc.ui.home;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseLazyFragment;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.content.ChartCard;
import com.github.tvbox.osc.pin.content.ChartKeyClassifier;
import com.github.tvbox.osc.pin.content.ContentFilterQueryBuilder;
import com.github.tvbox.osc.pin.content.ExternalChartCard;
import com.github.tvbox.osc.pin.content.OwnHomeRepository;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.local.LocalCategory;
import com.github.tvbox.osc.pin.local.LocalFilterPanel;
import com.github.tvbox.osc.ui.activity.CollectActivity;
import com.github.tvbox.osc.ui.activity.FastSearchActivity;
import com.github.tvbox.osc.ui.activity.HistoryActivity;
import com.github.tvbox.osc.ui.activity.LivePlayActivity;
import com.github.tvbox.osc.ui.activity.PushActivity;
import com.github.tvbox.osc.ui.activity.SearchActivity;
import com.github.tvbox.osc.ui.activity.SettingActivity;
import com.github.tvbox.osc.ui.activity.TransferActivity;
import com.github.tvbox.osc.ui.dialog.GridFilterDialog;
import com.github.tvbox.osc.ui.tv.widget.LoadMoreView;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.focus.FocusAnchor;
import com.github.tvbox.osc.util.focus.FocusCoordinator;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 自有首页各导航页（零配置直出内容库）：主页交错海报、热播、榜单浏览、筛选。
 *
 * <p>所有卡片统一以 {@link ChartCard} 渲染；TMDB 卡走 {@link WorkEntry#openFromPin}，
 * 外源卡绝不构造详情身份，仅以 displayTitle 跳严格包含搜索。</p>
 */
public final class OwnHomeFragment extends BaseLazyFragment {

    private static final String ARG_MODE = "own_mode";
    private static final String ARG_KEY = "own_key";
    private static final String ARG_TITLE = "own_title";

    private OwnHomeMode mode = OwnHomeMode.HOME;
    private String key = "";
    private String title = "";

    private OwnHomeQuickRow quickRow;
    private TvRecyclerView subTabRow;
    private TvRecyclerView ownGridView;
    private TextView tvStatus;
    private OwnHomeAdapter adapter;
    private OwnHomeSubTabAdapter subTabAdapter;
    private GridFilterDialog gridFilterDialog;
    private MovieSort.SortData sortData;

    private int seq;
    private int selectedTabIndex;
    private boolean loaded;
    private boolean pendingReload;
    private int filterPage = 1;
    private boolean filterHasMore;
    private boolean filterLoading;
    private String currentFilterKey = "";

    private float pullRefreshStartX;
    private float pullRefreshStartY;
    private boolean pullRefreshStartAtTop = false;
    private boolean pullRefreshReady = false;
    private int pullRefreshThreshold = 0;
    private View loadSirView = null;

    public static OwnHomeFragment newInstance(OwnHomeMode mode, String key, String title) {
        OwnHomeFragment f = new OwnHomeFragment();
        Bundle b = new Bundle();
        b.putSerializable(ARG_MODE, mode == null ? OwnHomeMode.HOME : mode);
        b.putString(ARG_KEY, key == null ? "" : key);
        b.putString(ARG_TITLE, title == null ? "" : title);
        f.setArguments(b);
        return f;
    }

    @Override
    protected int getLayoutResID() {
        return R.layout.fragment_own_home;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (ownGridView != null && ownGridView.getLayoutManager() == null) {
            ownGridView.setLayoutManager(new V7GridLayoutManager(mContext, 5));
        }
    }

    @Override
    protected void init() {
        Bundle args = getArguments();
        if (args != null) {
            Object m = args.getSerializable(ARG_MODE);
            mode = m instanceof OwnHomeMode ? (OwnHomeMode) m : OwnHomeMode.HOME;
            key = args.getString(ARG_KEY, "");
            title = args.getString(ARG_TITLE, "");
        }
        quickRow = findViewById(R.id.quickRow);
        subTabRow = findViewById(R.id.subTabRow);
        ownGridView = findViewById(R.id.ownGridView);
        tvStatus = findViewById(R.id.tvStatus);

        ownGridView.setLayoutManager(new V7GridLayoutManager(mContext, 5));
        // 对齐 GridFragment：越界键不消费，交给上层焦点链处理
        ownGridView.setOnInBorderKeyEventListener(new TvRecyclerView.OnInBorderKeyEventListener() {
            @Override
            public boolean onInBorderKeyEvent(int direction, View focused) {
                return false;
            }
        });
        adapter = new OwnHomeAdapter();
        // 审查 #3：注册 FocusAnchor 稳定 key，对照 GridFragment 保证异步刷新后 TV 焦点不丢
        FocusAnchor.setKeyExtractor(adapter, new FocusAnchor.KeyExtractor() {
            @Override
            public String keyOf(Object item, int position, View focusedView) {
                return cardFocusKey(item instanceof ChartCard ? (ChartCard) item : null);
            }
        });
        ownGridView.setAdapter(adapter);
        adapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter a, View view, int position) {
                FastClickCheckUtil.check(view);
                ChartCard card = adapter.getItem(position);
                onCardClick(card);
            }
        });
        // 对齐 GridFragment 长按速查/搜索逻辑：防抖后按标题直入快速搜索
        adapter.setOnItemLongClickListener(new BaseQuickAdapter.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(BaseQuickAdapter a, View view, int position) {
                FastClickCheckUtil.check(view);
                ChartCard card = adapter.getItem(position);
                if (card != null) {
                    String title = !TextUtils.isEmpty(card.searchTitle) ? card.searchTitle : card.displayTitle;
                    if (!TextUtils.isEmpty(title)) {
                        Bundle bundle = new Bundle();
                        bundle.putString("title", title);
                        jumpActivity(FastSearchActivity.class, bundle);
                    }
                }
                return true;
            }
        });

        if (mode == OwnHomeMode.HOME) {
            quickRow.setVisibility(View.VISIBLE);
            // 对齐 sourceQuickRow 焦点链：上键回主导航行 mGridView，下键进内容网格 ownGridView，不注册任何豁免
            quickRow.setNextFocusUp(R.id.mGridView);
            quickRow.setNextFocusDown(R.id.ownGridView);
            quickRow.setListener(quick -> {
                if (!isAdded() || mActivity == null || mActivity.isFinishing() || quick == null) return;
                switch (quick) {
                    case HISTORY:
                        startActivity(new Intent(mContext, HistoryActivity.class));
                        break;
                    case LIVE:
                        startActivity(new Intent(mContext, LivePlayActivity.class));
                        break;
                    case SEARCH:
                        startActivity(new Intent(mContext, SearchActivity.class));
                        break;
                    case CONFIG:
                        QuickConfigHelper.showApiDialog(mActivity);
                        break;
                    case LOCAL:
                        startActivity(new Intent(mContext, TransferActivity.class));
                        break;
                    case FAVORITE:
                        startActivity(new Intent(mContext, CollectActivity.class));
                        break;
                    case PUSH:
                        startActivity(new Intent(mContext, PushActivity.class));
                        break;
                    case SETTING:
                        startActivity(new Intent(mContext, SettingActivity.class));
                        break;
                    default:
                        break;
                }
            });
        }

        if (mode == OwnHomeMode.CHART) {
            subTabRow.setVisibility(View.VISIBLE);
            subTabRow.setLayoutManager(new V7LinearLayoutManager(mContext, 0, false));
            subTabAdapter = new OwnHomeSubTabAdapter();
            subTabRow.setAdapter(subTabAdapter);
            initChartTabs();
            subTabAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
                @Override
                public void onItemClick(BaseQuickAdapter a, View view, int position) {
                    if (position == selectedTabIndex) return;
                    selectedTabIndex = position;
                    loadSelectedTab();
                }
            });
        }

        if (mode == OwnHomeMode.FILTER) {
            boolean movie = !"tv".equals(key);
            sortData = new MovieSort.SortData();
            sortData.id = movie ? "own_filter_movie" : "own_filter_tv";
            sortData.name = movie ? "电影筛选" : "电视筛选";
            LocalCategory.ensureDefaultRows(sortData, movie ? LocalCategory.MOVIE : LocalCategory.TV);
            currentFilterKey = ContentFilterQueryBuilder.keyOf(sortData, movie);
            adapter.setEnableLoadMore(true);
            adapter.setLoadMoreView(new LoadMoreView());
            adapter.setOnLoadMoreListener(new BaseQuickAdapter.RequestLoadMoreListener() {
                @Override
                public void onLoadMoreRequested() {
                    if (!filterHasMore) {
                        adapter.loadMoreEnd();
                        return;
                    }
                    loadFilterPage(filterPage + 1);
                }
            }, ownGridView);
        }

        setLoadSir(ownGridView);
        initPullRefresh();
        load();
    }

    /** 对齐 GridFragment.initPullRefresh：顶部 6×touchSlop、纵向位移大于横向才触发刷新。 */
    private void initPullRefresh() {
        pullRefreshThreshold = ViewConfiguration.get(mContext).getScaledTouchSlop() * 6;
        ownGridView.addOnItemTouchListener(new RecyclerView.OnItemTouchListener() {
            @Override
            public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent event) {
                return handlePullRefreshTouch(rv, event);
            }

            @Override
            public void onTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent event) {
            }

            @Override
            public void onRequestDisallowInterceptTouchEvent(boolean disallowIntercept) {
            }
        });
        loadSirView = (View) ownGridView.getParent();
        if (loadSirView != null) {
            loadSirView.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    return handlePullRefreshTouch(v, event);
                }
            });
        }
    }

    private void bindPullRefreshTouch(View view) {
        if (view == null || view == ownGridView) return;
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return handlePullRefreshTouch(v, event);
            }
        });
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                bindPullRefreshTouch(group.getChildAt(i));
            }
        }
    }

    private boolean handlePullRefreshTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pullRefreshStartX = event.getX();
                pullRefreshStartY = event.getY();
                pullRefreshStartAtTop = !view.canScrollVertically(-1);
                pullRefreshReady = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float diffX = Math.abs(event.getX() - pullRefreshStartX);
                float diffY = event.getY() - pullRefreshStartY;
                pullRefreshReady = pullRefreshStartAtTop && diffY > pullRefreshThreshold && diffY > diffX;
                break;
            case MotionEvent.ACTION_UP:
                if (pullRefreshReady) {
                    pullRefreshReady = false;
                    forceReload();
                    return true;
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                pullRefreshReady = false;
                break;
        }
        return false;
    }

    @Override
    protected void showEmpty() {
        super.showEmpty();
        bindPullRefreshTouch(loadSirView);
    }

    @Override
    protected void onFragmentResume() {
        super.onFragmentResume();
        if (!loaded || pendingReload) load();
    }

    /** 返回本页时刷新数据（例如修改配置后不影响内容库，但可手动重试）。 */
    public void forceReload() {
        pendingReload = true;
        captureGridAnchor();
        if (loaded) load();
        restoreGridAnchor();
    }

    /** 对齐 GridFragment.isLoad()：供 HomeActivity 主导航下键越界判定使用。 */
    public boolean isLoaded() {
        return loaded;
    }

    /** 供主导航选中态同步筛选图标：仅 FILTER 页有有效 sortData。 */
    public int getFilterSelectCount() {
        return mode == OwnHomeMode.FILTER && sortData != null ? sortData.filterSelectCount() : 0;
    }

    /** 筛选页点击导航标题弹出既有筛选面板。 */
    public void showFilter() {
        if (mode != OwnHomeMode.FILTER || mContext == null || sortData == null) return;
        if (gridFilterDialog != null) {
            try {
                gridFilterDialog.dismiss();
            } catch (Throwable ignored) {
            }
            gridFilterDialog = null;
        }
        final boolean movie = !"tv".equals(key);
        gridFilterDialog = new GridFilterDialog(mContext);
        gridFilterDialog.setDismissRefreshEnabled(false);
        gridFilterDialog.setOnDismiss(new GridFilterDialog.Callback() {
            @Override
            public void change() {
                forceReload();
            }
        });
        LocalFilterPanel.populate(mContext, gridFilterDialog.filterRoot, sortData,
                movie ? LocalCategory.MOVIE : LocalCategory.TV, new Runnable() {
                    @Override
                    public void run() {
                        if (gridFilterDialog != null) gridFilterDialog.setChanged();
                        String next = ContentFilterQueryBuilder.keyOf(sortData, movie);
                        if (!next.equals(currentFilterKey)) {
                            currentFilterKey = next;
                            loadFilterPage(1);
                        }
                    }
                });
        gridFilterDialog.show();
    }

    // ---------------- 数据加载 ----------------

    /**
     * 卡片稳定焦点 key（对照 GridFragment.videoFocusKey 的 {@code sourceKey|vodId} 口径）。
     * 不使用 {@code #数字} 后缀，避免被 {@link FocusAnchor} 误判为「行内第 N 个可聚焦子 View」列号。
     */
    private static String cardFocusKey(ChartCard item) {
        if (item == null) return null;
        if (item.isTmdb() && item.tmdbCard != null) {
            return "own_tmdb|" + item.tmdbCard.id + "|" + item.tmdbCard.workType;
        }
        ExternalChartCard ext = item.externalCard;
        return "own_ext|" + (ext == null ? "" : ext.id) + "|"
                + (item.searchTitle == null ? "" : item.searchTitle);
    }

    /** setNewData / addData 前记锚点：优先真实焦点位置，其次 TvRecyclerView 派生选中位置。 */
    private void captureGridAnchor() {
        if (ownGridView == null || adapter == null) return;
        View focused = ownGridView.findFocus();
        int pos = focused == null
                ? ownGridView.getSelectedPosition()
                : FocusAnchor.positionOf(ownGridView, focused);
        String key = null;
        if (pos >= 0 && adapter.getData() != null && pos < adapter.getData().size()) {
            key = cardFocusKey(adapter.getData().get(pos));
        }
        FocusCoordinator.rememberAnchor(ownGridView, pos, key, ownGridView.hasFocus());
    }

    private void restoreGridAnchor() {
        if (ownGridView != null) FocusCoordinator.restoreAnchor(ownGridView);
    }

    private void load() {
        pendingReload = false;
        final int mySeq = ++seq;
        showLoading();
        switch (mode) {
            case HOME:
                OwnHomeRepository.loadHomeRows(new OwnHomeRepository.Callback<List<ChartCard>>() {
                    @Override
                    public void onSuccess(List<ChartCard> data) {
                        applyCards(mySeq, data);
                    }

                    @Override
                    public void onFailure(String msg) {
                        applyFailure(mySeq, msg);
                    }
                });
                break;
            case HOT:
                OwnHomeRepository.loadGroup(key, new OwnHomeRepository.Callback<List<ChartCard>>() {
                    @Override
                    public void onSuccess(List<ChartCard> data) {
                        applyCards(mySeq, data);
                    }

                    @Override
                    public void onFailure(String msg) {
                        applyFailure(mySeq, msg);
                    }
                });
                break;
            case CHART:
                loadSelectedTab();
                break;
            case FILTER:
                loadFilterPage(1);
                break;
            default:
                break;
        }
    }

    private void loadSelectedTab() {
        if (subTabAdapter == null || subTabAdapter.getData().isEmpty()) return;
        if (selectedTabIndex < 0 || selectedTabIndex >= subTabAdapter.getData().size()) {
            selectedTabIndex = 0;
        }
        final OwnHomeSubTabAdapter.Tab tab = subTabAdapter.getItem(selectedTabIndex);
        final int mySeq = ++seq;
        showLoading();
        OwnHomeRepository.Callback<List<ChartCard>> cb = new OwnHomeRepository.Callback<List<ChartCard>>() {
            @Override
            public void onSuccess(List<ChartCard> data) {
                applyCards(mySeq, data);
            }

            @Override
            public void onFailure(String msg) {
                applyFailure(mySeq, msg);
            }
        };
        if (tab.hotGroup) {
            OwnHomeRepository.loadGroup(tab.key, cb);
        } else {
            OwnHomeRepository.loadChart(tab.key, cb);
        }
    }

    private void loadFilterPage(final int page) {
        if (filterLoading) return;
        filterLoading = true;
        final int mySeq = ++seq;
        final boolean movie = !"tv".equals(key);
        if (page == 1) showLoading();
        JSONObject body = ContentFilterQueryBuilder.build(sortData, movie);
        OwnHomeRepository.loadFilter("", body, page,
                ContentFilterQueryBuilder.isOuamei(sortData),
                new OwnHomeRepository.Callback<OwnHomeRepository.FilterPage>() {
                    @Override
                    public void onSuccess(OwnHomeRepository.FilterPage fp) {
                        filterLoading = false;
                        if (mySeq != seq || !isAdded()) return;
                        filterPage = page;
                        filterHasMore = fp != null && fp.hasMore;
                        List<ChartCard> items = fp == null ? new ArrayList<ChartCard>() : fp.items;
                        if (page == 1) {
                            applyCards(mySeq, items);
                        } else {
                            captureGridAnchor();
                            adapter.addData(items);
                            restoreGridAnchor();
                            if (filterHasMore) adapter.loadMoreComplete();
                            else adapter.loadMoreEnd();
                        }
                    }

                    @Override
                    public void onFailure(String msg) {
                        filterLoading = false;
                        if (mySeq != seq || !isAdded()) return;
                        if (page == 1) applyFailure(mySeq, msg);
                        else adapter.loadMoreFail();
                    }
                });
    }

    private void applyCards(int mySeq, List<ChartCard> data) {
        if (mySeq != seq || !isAdded()) return;
        loaded = true;
        List<ChartCard> list = data == null ? new ArrayList<ChartCard>() : data;
        captureGridAnchor();
        adapter.setNewData(list);
        restoreGridAnchor();
        showSuccess();
        if (list.isEmpty()) {
            tvStatus.setText("暂无内容，可稍后重试");
            tvStatus.setVisibility(View.VISIBLE);
        } else {
            tvStatus.setVisibility(View.GONE);
        }
    }

    private void applyFailure(int mySeq, String msg) {
        if (mySeq != seq || !isAdded()) return;
        loaded = true;
        captureGridAnchor();
        adapter.setNewData(new ArrayList<ChartCard>());
        restoreGridAnchor();
        showSuccess();
        tvStatus.setText(TextUtils.isEmpty(msg) ? "内容库加载失败，请稍后重试" : msg);
        tvStatus.setVisibility(View.VISIBLE);
    }

    /** 动态探活 /v1/charts 并按词法构建子 tab；首屏 *_rank 立即展示，其余按需加载。 */
    private void initChartTabs() {
        final List<OwnHomeSubTabAdapter.Tab> tabs = new ArrayList<>();
        tabs.add(new OwnHomeSubTabAdapter.Tab(key, rankLabel(key), true));
        subTabAdapter.setNewData(tabs);
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                Map<String, String> titles = OwnHomeRepository.chartTitles();
                final List<OwnHomeSubTabAdapter.Tab> out = new ArrayList<>(tabs);
                boolean tvNav = "series_rank".equals(key) || key.contains("tv");
                for (Map.Entry<String, String> e : titles.entrySet()) {
                    String chartKey = e.getKey();
                    ChartKeyClassifier.Domain d = ChartKeyClassifier.domainOf(chartKey);
                    boolean match = tvNav
                            ? (d == ChartKeyClassifier.Domain.TV
                            || chartKey.contains("top250"))
                            : (d == ChartKeyClassifier.Domain.MOVIE
                            || (d == ChartKeyClassifier.Domain.EXTERNAL
                            && (chartKey.contains("movie") || chartKey.contains("top250"))));
                    if (!match) continue;
                    boolean exists = false;
                    for (OwnHomeSubTabAdapter.Tab t : out) {
                        if (t.key.equals(chartKey)) {
                            exists = true;
                            break;
                        }
                    }
                    if (!exists) {
                        out.add(new OwnHomeSubTabAdapter.Tab(chartKey,
                                TextUtils.isEmpty(e.getValue()) ? chartKey : e.getValue(), false));
                    }
                }
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isAdded() || subTabAdapter == null) return;
                        subTabAdapter.setNewData(out);
                    }
                });
            }
        });
    }

    private static String rankLabel(String key) {
        if ("movie_rank".equals(key)) return "电影热榜";
        if ("series_rank".equals(key)) return "剧集热榜";
        if ("variety_rank".equals(key)) return "综艺热榜";
        return "榜单首屏";
    }

    // ---------------- 卡片点击 ----------------

    private void onCardClick(ChartCard card) {
        if (card == null || mContext == null) return;
        if (card.isTmdb()) {
            // 仅 TMDB 卡生成 WorkMeta / WD_PIN_ID / WD_TMDB_ID，走既有简介页与播放匹配链路
            WorkEntry.openFromPin(mContext, card.tmdbCard, WorkEntry.FROM_HOME_LIST);
            return;
        }
        // 外源榜卡：绝不构造详情身份，仅以 displayTitle 跳严格包含搜索
        if (TextUtils.isEmpty(card.searchTitle)) return;
        Toast.makeText(mContext, R.string.own_external_search_tip, Toast.LENGTH_SHORT).show();
        Intent intent = new Intent(mContext, SearchActivity.class);
        intent.putExtra("title", card.searchTitle);
        startActivity(intent);
    }
}
