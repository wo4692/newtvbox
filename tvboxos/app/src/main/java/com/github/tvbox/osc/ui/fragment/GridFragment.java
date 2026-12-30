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
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.discover.DiscoverFilterBuilder;
import com.github.tvbox.osc.pin.discover.DiscoverQuery;
import com.github.tvbox.osc.pin.discover.DiscoverVideoMapper;
import com.github.tvbox.osc.pin.discover.TmdbDiscoverRepository;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.local.LocalCategory;
import com.github.tvbox.osc.pin.local.LocalFilterPanel;
import com.github.tvbox.osc.pin.search.TmdbVideoItem;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.activity.FastSearchActivity;
import com.github.tvbox.osc.ui.activity.SearchActivity;
import com.github.tvbox.osc.ui.adapter.GridAdapter;
import com.github.tvbox.osc.ui.dialog.GridFilterDialog;
import com.github.tvbox.osc.ui.tv.widget.LoadMoreView;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.focus.FocusAnchor;
import com.github.tvbox.osc.util.focus.FocusCoordinator;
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
    /** 当前分类是否由 TMDB discover 筛选接管（NONE / MOVIE / TV）。 */
    private int pinCat = LocalCategory.NONE;
    /** discover 请求代际号：丢弃过期回调。 */
    private int discoverSeq = 0;
    private boolean discoverLoading = false;
    /** 记录当前 LoadSir 是否为成功态，即时筛选避免重复 showSuccess 造成闪动。 */
    private boolean discoverSuccessShown = false;
    /** 首屏空结果但游标可续拉时，后续续拉仍按首屏口径渲染（showSuccess/setNewData）。 */
    private boolean discoverFirstPagePending = false;
    /** discover 结果条目缓存（卡片点击用 id 查回 TmdbVideoItem 进详情）。 */
    private final HashMap<String, TmdbVideoItem> discoverItems = new HashMap<>();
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
        FocusAnchor.setKeyExtractor(gridAdapter, new FocusAnchor.KeyExtractor() {
            @Override
            public String keyOf(Object item, int position, View focusedView) {
                return item instanceof Movie.Video ? videoFocusKey((Movie.Video) item) : null;
            }
        });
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
                    // 触底连按时同一页可能被重复请求 → 加载中忽略
                    if (discoverLoading) return;
                    loadDiscoverPage(page);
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
                    // TMDB discover 结果 → 走 TMDB 结果详情入口
                    if (DiscoverVideoMapper.SOURCE_KEY.equals(video.sourceKey)) {
                        openDiscoverVideo(video);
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
                    if (DiscoverVideoMapper.SOURCE_KEY.equals(video.sourceKey)) {
                        // 缓存未命中也要走 TMDB 详情入口，不能落到 openFromVideo 写成坏 seed
                        openDiscoverVideo(video);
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

    /** 稳定锚点 key：sourceKey|vodId，列表异步刷新后按此回焦。 */
    private static String videoFocusKey(Movie.Video video) {
        if (video == null) return null;
        return (video.sourceKey == null ? "" : video.sourceKey)
                + "|" + (video.id == null ? "" : video.id);
    }

    /** setNewData 前记锚点：优先真实焦点位置，其次 TvRecyclerView 派生选中位置。 */
    private void captureGridAnchor() {
        if (mGridView == null || gridAdapter == null) return;
        View focused = mGridView.findFocus();
        int pos = focused == null
                ? mGridView.getSelectedPosition()
                : FocusAnchor.positionOf(mGridView, focused);
        String key = null;
        if (pos >= 0 && gridAdapter.getData() != null && pos < gridAdapter.getData().size()) {
            key = videoFocusKey(gridAdapter.getData().get(pos));
        }
        FocusCoordinator.rememberAnchor(mGridView, pos, key, mGridView.hasFocus());
    }

    private void restoreGridAnchor() {
        if (mGridView != null) FocusCoordinator.restoreAnchor(mGridView);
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
                        captureGridAnchor();
                        gridAdapter.setNewData(absXml.movie.videoList);
                        restoreGridAnchor();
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
        discoverSuccessShown = false;
        discoverFirstPagePending = false;
        showLoading();
        isLoad = false;
        hasActionItems = false;
        scrollTop();
        toggleFilterColor();
        // 电影/电视剧筛选分类由 TMDB discover 官方口径接管，其余分类走原站点路径
        pinCat = LocalCategory.detect(sortData);
        if (pinCat != LocalCategory.NONE) {
            LocalCategory.ensureDefaultRows(sortData, pinCat);
            isRequesting = false;
            discoverItems.clear();
            loadDiscoverPage(1);
            return;
        }
        isRequesting = true;
        sourceViewModel.getList(sortData, page);
    }

    // ---------------- TMDB discover 分页 ----------------

    private void loadDiscoverPage(int requestPage) {
        loadDiscoverPage(requestPage, false);
    }

    /** 确认键即时筛选入口——不走 initData（避免 showLoading/scrollTop/抢焦点），仅更新网格数据。 */
    private void applyDiscoverFilterImmediately() {
        if (pinCat == LocalCategory.NONE || sortData == null || mContext == null) return;
        loadDiscoverPage(1, true);
    }

    private void loadDiscoverPage(final int requestPage, final boolean skipLoadSir) {
        if (sortData == null || mContext == null) return;
        final int pageNo = requestPage < 1 ? 1 : requestPage;
        if (pageNo != 1 && discoverLoading) return;
        final int seq = ++discoverSeq;
        // M1：仅新筛选/刷新（pageNo==1）取消旧游标；翻页必须复用游标续拉
        // M8：刷新/筛选变更清内存缓存，避免热度排序刷新仍见旧页
        if (pageNo == 1) {
            TmdbDiscoverRepository.cancel();
            TmdbDiscoverRepository.invalidate();
        }
        discoverLoading = true;
        if (pageNo == 1) discoverItems.clear();
        DiscoverQuery q = DiscoverFilterBuilder.build(sortData, pinCat);
        TmdbDiscoverRepository.nextPage(q, pageNo, new TmdbDiscoverRepository.Callback() {
            @Override
            public void onPage(TmdbDiscoverRepository.PageResult result, PinException err) {
                if (seq != discoverSeq) return;
                discoverLoading = false;
                if (!isAdded()) return;
                // 多 GridFragment 共享静态游标：其它页 cancel() 作废本页在途请求时仅复位 loading，
                // 不提示错误、不回退本地库口径，避免翻页被 discoverLoading 永久拦截
                if (err != null && err.canceled) {
                    discoverFirstPagePending = false;
                    return;
                }
                // 断网 / TMDB 失败：提示重试，绝不回退本地库口径
                if (err != null) {
                    onDiscoverError(pageNo, err);
                    return;
                }
                onDiscoverPage(pageNo, result, skipLoadSir);
            }
        });
    }

    /** discover 失败：Toast 友好提示、保留旧列表、可下拉 / 触底重试。 */
    private void onDiscoverError(int pageNo, PinException err) {
        if (gridAdapter == null) return;
        discoverFirstPagePending = false;
        isRequesting = false;
        String msg = TmdbDiscoverRepository.friendlyMessage(err);
        if (pageNo == 1) {
            if (gridAdapter.getData() == null || gridAdapter.getData().isEmpty()) {
                hasActionItems = false;
                isLoad = false;
                discoverSuccessShown = false;
                showEmpty();
            }
            gridAdapter.setEnableLoadMore(false);
            Toast.makeText(getContext(), "筛选加载失败（" + msg + "），下拉可重试",
                    Toast.LENGTH_LONG).show();
        } else {
            gridAdapter.loadMoreFail();
            Toast.makeText(getContext(), "筛选加载失败（" + msg + "）",
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** discover 卡片点击/长按：从缓存还原 TmdbVideoItem 进统一 TMDB 详情入口。 */
    private void openDiscoverVideo(Movie.Video video) {
        if (video == null) return;
        TmdbVideoItem item = discoverItems.get(video.id);
        if (item == null) item = DiscoverVideoMapper.fromVideo(video);
        WorkEntry.openFromTmdbResult(mContext, item, WorkEntry.FROM_FILTER);
    }

    private void onDiscoverPage(int pageNo, TmdbDiscoverRepository.PageResult pr, boolean skipLoadSir) {
        if (gridAdapter == null) return;
        List<TmdbVideoItem> items = pr == null ? null : pr.items;
        if (items == null || items.isEmpty()) {
            // M9：单次 runPage 受 20 网络页 / 60s 上限可能返回空 items，但游标仍可续拉；
            // 不能误判终点、禁止触底加载，否则过滤掉整批时会漏片
            if (pr != null && !pr.exhausted && !pr.hitPageCap) {
                gridAdapter.loadMoreComplete();
                gridAdapter.setEnableLoadMore(true);
                if (discoverFirstPagePending || pageNo == 1) {
                    // 首屏空白且游标可续：直接续拉，避免停在 Loading/空态且无法操作
                    discoverFirstPagePending = true;
                    Toast.makeText(getContext(), "正在加载更多，请稍候", Toast.LENGTH_SHORT).show();
                    loadDiscoverPage(pageNo + 1);
                }
                return;
            }
            discoverFirstPagePending = false;
            hasActionItems = false;
            discoverSuccessShown = false;
            if (pageNo == 1) gridAdapter.setNewData(new ArrayList<Movie.Video>());
            if (pr != null && pr.hitPageCap) {
                Toast.makeText(getContext(), "没有更多了", Toast.LENGTH_SHORT).show();
            }
            gridAdapter.loadMoreEnd();
            gridAdapter.setEnableLoadMore(false);
            if (pageNo == 1) showEmpty();
            return;
        }
        boolean asFirstPage = pageNo == 1 || discoverFirstPagePending;
        discoverFirstPagePending = false;
        ArrayList<Movie.Video> videos = new ArrayList<>();
        for (TmdbVideoItem item : items) {
            if (item == null) continue;
            videos.add(DiscoverVideoMapper.toVideo(item));
            discoverItems.put(DiscoverVideoMapper.idOf(item), item);
        }
        if (asFirstPage) {
            if (!skipLoadSir || !discoverSuccessShown) {
                showSuccess();
                discoverSuccessShown = true;
            }
            isLoad = true;
            hasActionItems = hasActionVideo(videos);
            captureGridAnchor();
            gridAdapter.setNewData(videos);
            restoreGridAnchor();
        } else {
            hasActionItems = hasActionItems || hasActionVideo(videos);
            gridAdapter.addData(videos);
        }
        page = pageNo + 1;
        // 终点只由「服务端耗尽且 buffer 空」或 500 页上限判定，不看 total_pages
        if (pr != null && (pr.exhausted || pr.hitPageCap)) {
            gridAdapter.loadMoreEnd();
            gridAdapter.setEnableLoadMore(false);
            if (pr.hitPageCap || pageNo > 1) Toast.makeText(getContext(), "没有更多了", Toast.LENGTH_SHORT).show();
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
        if (pinCat == LocalCategory.NONE) {
            pinCat = LocalCategory.detect(sortData);
        }
        if (pinCat != LocalCategory.NONE) {
            // 接管瞬间即补齐默认行，保证面板与 DiscoverFilterBuilder 参数构建可用
            LocalCategory.ensureDefaultRows(sortData, pinCat);
        }
        // 接管分类确认键即时生效，关闭面板不再重复刷新；其它分类维持关闭面板才刷新
        gridFilterDialog.setDismissRefreshEnabled(pinCat == LocalCategory.NONE);
        gridFilterDialog.setOnDismiss(new GridFilterDialog.Callback() {
            @Override
            public void change() {
                forceRefresh();
            }
        });
        if (pinCat != LocalCategory.NONE) {
            // UI 零重写：复用 LocalFilterPanel，确认键直接驱动 TMDB discover
            LocalFilterPanel.populate(context, gridFilterDialog.filterRoot, sortData, pinCat, new Runnable() {
                @Override
                public void run() {
                    if (gridFilterDialog != null) gridFilterDialog.setChanged();
                    applyDiscoverFilterImmediately();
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
            // 旧请求由 discoverSeq 代际号 + 仓库代际取消丢弃
            discoverSeq++;
            TmdbDiscoverRepository.cancel();
            TmdbDiscoverRepository.invalidate();
            discoverLoading = false;
            discoverFirstPagePending = false;
            page = 1;
            initData();
            return;
        }
        if (isRequesting) return;
        page = 1;
        initData();
    }

    @Override
    public void onDestroyView() {
        // 页面销毁时取消在途 discover 请求并释放条目缓存
        discoverSeq++;
        TmdbDiscoverRepository.cancel();
        discoverItems.clear();
        discoverLoading = false;
        discoverFirstPagePending = false;
        super.onDestroyView();
    }
}
