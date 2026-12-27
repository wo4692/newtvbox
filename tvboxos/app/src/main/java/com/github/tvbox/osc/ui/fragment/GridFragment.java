package com.github.tvbox.osc.ui.fragment;

import android.content.Context;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.BounceInterpolator;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseLazyFragment;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.local.LocalCategory;
import com.github.tvbox.osc.pin.local.LocalFilterBuilder;
import com.github.tvbox.osc.pin.local.LocalFilterPanel;
import com.github.tvbox.osc.pin.local.LocalFilterQuery;
import com.github.tvbox.osc.pin.local.LocalLibrary;
import com.github.tvbox.osc.pin.local.LocalWork;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.activity.FastSearchActivity;
import com.github.tvbox.osc.ui.activity.SearchActivity;
import com.github.tvbox.osc.ui.adapter.GridAdapter;
import com.github.tvbox.osc.ui.dialog.GridFilterDialog;
import com.github.tvbox.osc.ui.tv.widget.LoadMoreView;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.orhanobut.hawk.Hawk;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import org.greenrobot.eventbus.EventBus;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Stack;

/**
 * @author pj567
 * @date :2020/12/21
 * @description:
 */
public class GridFragment extends BaseLazyFragment {
    private MovieSort.SortData sortData = null;
    private TvRecyclerView mGridView;
    private SourceViewModel sourceViewModel;
    private GridFilterDialog gridFilterDialog;
    private GridAdapter gridAdapter;
    private int page = 1;
    private int maxPage = 1;
    private boolean isLoad = false;
    private boolean isRequesting = false;
    /** v3.1.1：当前分类是否由本地库接管（NONE / MOVIE / TV）。 */
    private int pinCat = LocalCategory.NONE;
    /** 本地库请求代际号：丢弃过期回调。 */
    private int localSeq = 0;
    private boolean localLoading = false;
    /** v3.1.2：记录当前 LoadSir 是否为成功态，即时筛选避免重复 showSuccess 造成闪动。 */
    private boolean localSuccessShown = false;
    /** 本地库结果行缓存（卡片点击用 id 查回 tmdbId/titleOrig 等字段）。 */
    private final HashMap<String, LocalWork> localWorks = new HashMap<>();
    private boolean hasActionItems = false;
    private boolean isTop = true;
    private View focusedView = null;
    private float pullRefreshStartX;
    private float pullRefreshStartY;
    private boolean pullRefreshStartAtTop = false;
    private boolean pullRefreshReady = false;
    private int pullRefreshThreshold = 0;
    private View loadSirView = null;

    private static class GridInfo{
        public String sortID="";
        public TvRecyclerView mGridView;
        public GridAdapter gridAdapter;
        public int page = 1;
        public int maxPage = 1;
        public boolean isLoad = false;
        public boolean hasActionItems = false;
        public View focusedView= null;
    }
    Stack<GridInfo> mGrids = new Stack<GridInfo>(); //ui栈

    public static GridFragment newInstance(MovieSort.SortData sortData) {
        return new GridFragment().setArguments(sortData);
    }

    public GridFragment setArguments(MovieSort.SortData sortData) {
        this.sortData = sortData;
        return this;
    }

    @Override
    protected int getLayoutResID() {
        return R.layout.fragment_grid;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        TvRecyclerView gridView = view.findViewById(R.id.mGridView);
        if (gridView != null && gridView.getLayoutManager() == null) {
            gridView.setLayoutManager(new V7LinearLayoutManager(mContext, 1, false));
        }
    }

    @Override
    protected void init() {
        initView();
        initViewModel();
        initData();
    }

    private void changeView(String id,Boolean isFolder){
        if(isFolder){
            this.sortData.flag =style==null?"1":"2"; // 修改sortData.flag
        }else {
            this.sortData.flag ="2"; // 修改sortData.flag
        }
        initView();
        this.sortData.id =id; // 修改sortData.id为新的ID
        initViewModel();
        initData();
    }
    public boolean isFolederMode(){ return (getUITag() =='1'); }
    // 获取当前页面UI的显示模式 ‘0’ 正常模式 '1' 文件夹模式 '2' 显示缩略图的文件夹模式
    public char getUITag(){
        return (sortData == null || sortData.flag == null || sortData.flag.length() ==0 || style!=null) ?  '0' : sortData.flag.charAt(0);
    }
    // 是否允许聚合搜索 sortData.flag的第二个字符为‘1’时允许聚搜
    public boolean enableFastSearch(){  return sortData.flag == null || sortData.flag.length() < 2 || (sortData.flag.charAt(1) == '1'); }
    // 保存当前页面
    private void saveCurrentView(){
        if(this.mGridView == null) return;
        GridInfo info = new GridInfo();
        info.sortID = this.sortData.id;
        info.mGridView = this.mGridView;
        info.gridAdapter = this.gridAdapter;
        info.page = this.page;
        info.maxPage = this.maxPage;
        info.isLoad = this.isLoad;
        info.hasActionItems = this.hasActionItems;
        info.focusedView = this.focusedView;
        this.mGrids.push(info);
    }
    // 丢弃当前页面，将页面还原成上一个保存的页面
    public boolean restoreView(){
        if(mGrids.empty()) return false;
        this.showSuccess();
        ((ViewGroup) mGridView.getParent()).removeView(this.mGridView); // 重父窗口移除当前控件
        GridInfo info = mGrids.pop();// 还原上次保存的控件
        this.sortData.id = info.sortID;
        this.mGridView = info.mGridView;
        this.gridAdapter = info.gridAdapter;
        this.page = info.page;
        this.maxPage = info.maxPage;
        this.isLoad = info.isLoad;
        this.hasActionItems = info.hasActionItems;
        this.focusedView = info.focusedView;
        this.mGridView.setVisibility(View.VISIBLE);
//        if(this.focusedView != null){ this.focusedView.requestFocus(); }
        if(mGridView != null) mGridView.requestFocus();
        return true;
    }

    private ImgUtil.Style style;
    // 更改当前页面
    private void createView() {
        this.saveCurrentView(); // 保存当前页面
        if(mGridView == null){ // 从layout中拿view
            mGridView = findViewById(R.id.mGridView);
        }else{ // 复制当前view
            TvRecyclerView v3 = new TvRecyclerView(this.mContext);
            v3.setSpacingWithMargins(10,10);
            v3.setLayoutParams(mGridView.getLayoutParams());
            v3.setPadding(mGridView.getPaddingLeft(), mGridView.getPaddingTop(), mGridView.getPaddingRight(), mGridView.getPaddingBottom());
            v3.setClipToPadding(mGridView.getClipToPadding());
            ((ViewGroup) mGridView.getParent()).addView(v3);
            mGridView.setVisibility(View.GONE);
            mGridView = v3;
            mGridView.setVisibility(View.VISIBLE);
        }
        mGridView.setHasFixedSize(true);
        style=ImgUtil.initStyle();
        gridAdapter = new GridAdapter(isFolederMode(), style);
        this.page =1;
        this.maxPage =1;
        this.isLoad = false;
    }

    private void initView() {
        this.createView();
        if(isFolederMode()){
            mGridView.setLayoutManager(new V7LinearLayoutManager(this.mContext, 1, false));
        }else{
            int spanCount = isBaseOnWidth() ? 5 : 6;
            if (style != null) {
                spanCount = ImgUtil.spanCountByStyle(style, spanCount);
            }
            if (spanCount == 1) {
                mGridView.setLayoutManager(new V7LinearLayoutManager(mContext, spanCount, false));
            } else {
                mGridView.setLayoutManager(new V7GridLayoutManager(mContext, spanCount));
            }
        }
        mGridView.setAdapter(gridAdapter);

        gridAdapter.setOnLoadMoreListener(new BaseQuickAdapter.RequestLoadMoreListener() {
            @Override
            public void onLoadMoreRequested() {
                gridAdapter.setEnableLoadMore(true);
                if (pinCat != LocalCategory.NONE) {
                    // v3.1.1 审查 I2：本地查询很快，触底连按时同一页可能被重复请求 → 加载中忽略
                    if (localLoading) return;
                    loadLocalPage(page);
                } else {
                    sourceViewModel.getList(sortData, page);
                }
            }
        }, mGridView);
        mGridView.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
                itemView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(300).setInterpolator(new BounceInterpolator()).start();
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
                itemView.animate().scaleX(1.05f).scaleY(1.05f).setDuration(300).setInterpolator(new BounceInterpolator()).start();
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {

            }
        });
        mGridView.setOnInBorderKeyEventListener(new TvRecyclerView.OnInBorderKeyEventListener() {
            @Override
            public boolean onInBorderKeyEvent(int direction, View focused) {
                if (direction == View.FOCUS_UP) {
                }
                return false;
            }
        });
        gridAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                Movie.Video video = gridAdapter.getData().get(position);
                if (video != null) {
                    if (video.action != null) {
                        sourceViewModel.action(video.sourceKey, video.action);
                        return;
                    }
                    // v3.1.1：本地库结果 → 统一详情入口（带 pinId/tmdbId/title/titleOrig/year/poster/workType）
                    if (LocalLibrary.SOURCE_KEY.equals(video.sourceKey)) {
                        openLocalVideo(video);
                        return;
                    }
                    Bundle bundle = new Bundle();
                    bundle.putString("id", video.id);
                    bundle.putString("sourceKey", video.sourceKey);
                    bundle.putString("title", video.name);
                    if( video.tag !=null && (video.tag.equals("folder") || video.tag.equals("cover"))){
                        focusedView = view;
                        if(("12".indexOf(getUITag()) != -1)){
                            changeView(video.id,video.tag.equals("folder"));
                        }else {
                            changeView(video.id,false);
                        }
                    }
                    else{
                        if (video.id != null && video.id.startsWith("msearch:")) {
                            if (Hawk.get(HawkConfig.FAST_SEARCH_MODE, true) && enableFastSearch()) {
                                jumpActivity(FastSearchActivity.class, bundle);
                            } else {
                                jumpActivity(SearchActivity.class, bundle);
                            }
                        } else {
                            bundle.putString("picture", video.pic);
                            // v3.1.0：影片点击统一进入新详情页 WorkDetailActivity（详情页再预检起播）
                            com.github.tvbox.osc.pin.entry.WorkEntry.openFromVideo(
                                    mContext, video, com.github.tvbox.osc.pin.entry.WorkEntry.FROM_HOME_LIST);
                        }
                    }

                }
            }
        });
        gridAdapter.setOnItemLongClickListener(new BaseQuickAdapter.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                Movie.Video video = gridAdapter.getData().get(position);
                if (video != null) {
                    if (LocalLibrary.SOURCE_KEY.equals(video.sourceKey)) {
                        // 审查 I5：缓存未命中也要走本地详情入口，不能落到 openFromVideo 写成坏 seed
                        openLocalVideo(video);
                        return true;
                    }
                    Bundle bundle = new Bundle();
                    bundle.putString("id", video.id);
                    bundle.putString("sourceKey", video.sourceKey);
                    bundle.putString("title", video.name);
                    if (video.id != null && video.id.startsWith("msearch:")) {
                        bundle.putString("picture", video.pic);
                        jumpActivity(DetailActivity.class, bundle);
                    } else {
                        jumpActivity(FastSearchActivity.class, bundle);
                    }
                }
                return true;
            }
        });
        gridAdapter.setLoadMoreView(new LoadMoreView());
        setLoadSir2(mGridView);
        initPullRefresh();
    }

    private void initPullRefresh() {
        pullRefreshThreshold = ViewConfiguration.get(mContext).getScaledTouchSlop() * 6;
        mGridView.addOnItemTouchListener(new RecyclerView.OnItemTouchListener() {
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
        loadSirView = (View) mGridView.getParent();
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
        if (view == null || view == mGridView) return;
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
                    forceRefresh();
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

    private void initViewModel() {
        if(sourceViewModel != null) { return;}
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        sourceViewModel.listResult.observe(this, new Observer<AbsXml>() {
            @Override
            public void onChanged(AbsXml absXml) {
                isRequesting = false;
                if (absXml != null && absXml.movie != null && absXml.movie.videoList != null && absXml.movie.videoList.size() > 0) {
                    if (page == 1) {
                        showSuccess();
                        isLoad = true;
                        hasActionItems = hasActionVideo(absXml.movie.videoList);
                        gridAdapter.setNewData(absXml.movie.videoList);
                    } else {
                        hasActionItems = hasActionItems || hasActionVideo(absXml.movie.videoList);
                        gridAdapter.addData(absXml.movie.videoList);
                    }
                    page++;
                    maxPage = absXml.movie.pagecount;
                    if (maxPage>0 && page > maxPage) {
                        gridAdapter.loadMoreEnd();
                        gridAdapter.setEnableLoadMore(false);
                        if(page>2)Toast.makeText(getContext(), "没有更多了", Toast.LENGTH_SHORT).show();
                    }else {
                        gridAdapter.loadMoreComplete();
                        gridAdapter.setEnableLoadMore(true);
                    }
                } else {
                    if (page == 1) {
                        hasActionItems = false;
                        showEmpty();
                    } else if(page > 2){// 只有一页数据时不提示
                        Toast.makeText(getContext(), "没有更多了", Toast.LENGTH_SHORT).show();
                    }
                    gridAdapter.loadMoreEnd();
                    gridAdapter.setEnableLoadMore(false);
                }
            }
        });
        sourceViewModel.actionResult.observe(this, new Observer<JSONObject>() {
            @Override
            public void onChanged(JSONObject jsonObject) {
                if (jsonObject == null) return;
                String msg = jsonObject.optString("msg");
                if (!msg.isEmpty()) {
                    Toast.makeText(getContext(), msg, Toast.LENGTH_SHORT).show();
                    forceRefresh();
                }
            }
        });
    }

    public boolean isLoad() {
        return isLoad || !mGrids.empty(); //如果有缓存页的话也可以认为是加载了数据的
    }

    public boolean shouldReloadOnSelect() {
        return !isRequesting && mGrids.empty() && (hasActionItems || !isLoad);
    }

    private void initData() {
        localSuccessShown = false;
        showLoading();
        isLoad = false;
        hasActionItems = false;
        scrollTop();
        toggleFilterColor();
        // v3.1.1：只有「电影筛选 / 电视筛选」两个分类由本地库接管，其余分类走原站点路径
        // 审查 M3：回滚开关（PinConfig.localLibraryEnabled()）必须对列表生效，false 时走原站点路径
        pinCat = PinConfig.localLibraryEnabled() ? LocalCategory.detect(sortData) : LocalCategory.NONE;
        if (pinCat != LocalCategory.NONE) {
            isRequesting = false;
            localWorks.clear();
            loadLocalPage(1);
            return;
        }
        isRequesting = true;
        sourceViewModel.getList(sortData, page);
    }

    // ---------------- v3.1.1 本地库分页 ----------------

    private void loadLocalPage(int requestPage) {
        loadLocalPage(requestPage, false);
    }

    /**
     * v3.1.2：确认键即时筛选入口——不走 initData（避免 showLoading/scrollTop/抢焦点），
     * 用 localSeq 丢弃过期回调，仅更新 gridAdapter 数据。
     */
    private void applyLocalFilterImmediately() {
        if (pinCat == LocalCategory.NONE || sortData == null || mContext == null) return;
        loadLocalPage(1, true);
    }

    private void loadLocalPage(final int requestPage, final boolean skipLoadSir) {
        if (sortData == null || mContext == null) return;
        final int pageNo = requestPage < 1 ? 1 : requestPage;
        // 审查 I2：翻页请求加载中直接忽略（page==1 的强制刷新/换筛选条件不受限）
        if (pageNo != 1 && localLoading) return;
        // 审查 M3：失败态在下次查询/重进分类时自动重试一次（幂等，非 IO）
        LocalLibrary.retryIfFailed();
        final int seq = ++localSeq;
        localLoading = true;
        if (pageNo == 1) localWorks.clear();
        LocalFilterQuery q = LocalFilterBuilder.build(sortData, pinCat, pageNo);
        LocalLibrary.queryAsync(q, new LocalLibrary.Callback() {
            @Override
            public void onPage(LocalLibrary.LocalPage lp, Throwable err) {
                if (seq != localSeq) return;
                localLoading = false;
                if (!isAdded()) return;
                // 审查 M3：查询失败不能伪装成「暂无数据」
                if (err != null) {
                    onLocalError(pageNo, err);
                    return;
                }
                onLocalPage(pageNo, lp, skipLoadSir);
            }
        });
    }

    /** 本地库查询失败：Toast 友好提示、保留旧列表、可再次触发重试（下拉刷新 / 重进分类 / 再触底）。 */
    private void onLocalError(int pageNo, Throwable err) {
        if (gridAdapter == null) return;
        isRequesting = false;
        String raw = err == null || err.getMessage() == null ? "" : err.getMessage();
        String msg = PinText.friendlyError(raw, "请稍后重试");
        if (pageNo == 1) {
            // 不覆盖已有列表（若之前成功过，保留旧结果）；无旧数据时走空态（空态已绑定下拉刷新）
            if (gridAdapter.getData() == null || gridAdapter.getData().isEmpty()) {
                hasActionItems = false;
                isLoad = false;
                localSuccessShown = false;
                showEmpty();
            }
            gridAdapter.setEnableLoadMore(false);
            Toast.makeText(getContext(), "片库数据暂不可用（" + msg + "），下拉可重试", Toast.LENGTH_LONG).show();
        } else {
            // 触底翻页失败：标记失败，用户再次触底会重试（loadMoreFail 允许重新触发）
            gridAdapter.loadMoreFail();
            Toast.makeText(getContext(), "片库数据暂不可用（" + msg + "）", Toast.LENGTH_SHORT).show();
        }
    }

    /** 本地库卡片点击/长按：优先用缓存行（含 tmdbId/titleOrig 等）；缓存未命中时用最小字段兜底打开。 */
    private void openLocalVideo(Movie.Video video) {
        if (video == null) return;
        LocalWork lw = localWorks.get(video.id);
        if (lw == null) {
            lw = new LocalWork();
            try {
                lw.id = Long.parseLong(video.id);
            } catch (Throwable ignored) {
                lw.id = 0;
            }
            lw.title = video.name == null ? "" : video.name;
            lw.poster = video.pic == null ? "" : video.pic;
            lw.year = video.year;
            lw.channel = LocalWork.channelOfLiteral(video.tag);
        }
        WorkEntry.openFromPin(mContext, lw.toPinWork(), WorkEntry.FROM_HOME_LIST);
    }

    private void onLocalPage(int pageNo, LocalLibrary.LocalPage lp) {
        onLocalPage(pageNo, lp, false);
    }

    private void onLocalPage(int pageNo, LocalLibrary.LocalPage lp, boolean skipLoadSir) {
        if (gridAdapter == null) return;
        if (lp == null || lp.items == null || lp.items.isEmpty()) {
            if (pageNo == 1) {
                hasActionItems = false;
                localSuccessShown = false;
                gridAdapter.setNewData(new ArrayList<Movie.Video>());
                showEmpty();
            } else if (pageNo > 2) {
                Toast.makeText(getContext(), "没有更多了", Toast.LENGTH_SHORT).show();
            }
            gridAdapter.loadMoreEnd();
            gridAdapter.setEnableLoadMore(false);
            return;
        }
        ArrayList<Movie.Video> videos = new ArrayList<>();
        for (LocalWork w : lp.items) {
            if (w == null) continue;
            videos.add(w.toVideo());
            localWorks.put(String.valueOf(w.id), w);
        }
        if (pageNo == 1) {
            if (!skipLoadSir || !localSuccessShown) {
                showSuccess();
                localSuccessShown = true;
            }
            isLoad = true;
            hasActionItems = hasActionVideo(videos);
            gridAdapter.setNewData(videos);
        } else {
            hasActionItems = hasActionItems || hasActionVideo(videos);
            gridAdapter.addData(videos);
        }
        page = pageNo + 1;
        maxPage = (lp.total + LocalFilterQuery.PAGE_LIMIT - 1) / LocalFilterQuery.PAGE_LIMIT;
        if (maxPage < 1) maxPage = 1;
        boolean hasMore = pageNo * LocalFilterQuery.PAGE_LIMIT < lp.total;
        if (!hasMore) {
            gridAdapter.loadMoreEnd();
            gridAdapter.setEnableLoadMore(false);
            if (pageNo > 1) Toast.makeText(getContext(), "没有更多了", Toast.LENGTH_SHORT).show();
        } else {
            gridAdapter.loadMoreComplete();
            gridAdapter.setEnableLoadMore(true);
        }
    }

    private boolean hasActionVideo(List<Movie.Video> videos) {
        if (videos == null) return false;
        for (Movie.Video video : videos) {
            if (video != null && video.action != null) return true;
        }
        return false;
    }

    private void toggleFilterColor() {
        if (sortData != null) {
            int count = sortData.filterSelectCount();
            EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_FILTER_CHANGE, count));
        }
    }

    public boolean isTop() {
        return isTop;
    }

    public void scrollTop() {
        isTop = true;
        if (mGridView == null) return;
        mGridView.scrollToPosition(0);
    }

    public void showFilter() {
        if (sortData == null) return;
        if (gridFilterDialog != null) {
            try {
                gridFilterDialog.dismiss();
            } catch (Throwable ignored) {
            }
            gridFilterDialog = null;
        }
        gridFilterDialog = new GridFilterDialog(mContext);
        setFilterDialogData();
        gridFilterDialog.show();
    }

    public void setFilterDialogData() {
        Context context = getContext();
        if (context == null || gridFilterDialog == null || sortData == null) return;
        if (pinCat == LocalCategory.NONE && PinConfig.localLibraryEnabled()) {
            pinCat = LocalCategory.detect(sortData);
        }
        // v3.1.2：两个接管分类确认键即时生效，关闭面板不再重复刷新；其它分类维持关闭面板才刷新
        gridFilterDialog.setDismissRefreshEnabled(pinCat == LocalCategory.NONE);
        gridFilterDialog.setOnDismiss(new GridFilterDialog.Callback() {
            @Override
            public void change() {
                forceRefresh();
            }
        });
        if (pinCat != LocalCategory.NONE) {
            // v3.1.1：两个接管分类使用本地库筛选条（TMDB 题材多选 AND / 评分多选并集）
            LocalFilterPanel.populate(context, gridFilterDialog.filterRoot, sortData, pinCat, new Runnable() {
                @Override
                public void run() {
                    if (gridFilterDialog != null) gridFilterDialog.setChanged();
                    applyLocalFilterImmediately();
                }
            });
            return;
        }
        // 其它分类：TVBox 原版单选筛选（GridFilterDialog.setData）
        if (sortData.filters != null && sortData.filters.size() > 0) {
            gridFilterDialog.setData(sortData);
        }
    }

    public void forceRefresh() {
        if (mGridView == null || gridAdapter == null || sourceViewModel == null) return;
        if (pinCat != LocalCategory.NONE) {
            // 本地查询无网络成本，旧请求由 localSeq 代际号丢弃
            page = 1;
            LocalLibrary.retryIfFailed();
            initData();
            return;
        }
        if (isRequesting) return;
        page = 1;
        initData();
    }

    @Override
    public void onDestroyView() {
        // 审查 G7：页面销毁时释放本地行缓存，避免 Fragment 存活期间无界增长
        localWorks.clear();
        localLoading = false;
        super.onDestroyView();
    }
}
