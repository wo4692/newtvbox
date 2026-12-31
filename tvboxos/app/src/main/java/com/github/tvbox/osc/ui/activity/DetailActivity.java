package com.github.tvbox.osc.ui.activity;

import android.annotation.SuppressLint;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.text.Html;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.content.ClipboardManager;
import android.content.ClipData;

import androidx.fragment.app.FragmentContainerView;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearSmoothScroller;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cache.CacheManager;
import com.github.tvbox.osc.cache.RoomDataManger;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.local.PinBindingStore;
import com.github.tvbox.osc.pin.meta.ProgressKey;
import com.github.tvbox.osc.ui.adapter.SeriesAdapter;
import com.github.tvbox.osc.ui.adapter.SeriesFlagAdapter;
import com.github.tvbox.osc.ui.dialog.DescDialog;
import com.github.tvbox.osc.ui.dialog.QuickSearchDialog;
import com.github.tvbox.osc.ui.fragment.PlayFragment;
import com.github.tvbox.osc.util.DefaultConfig;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.SearchHelper;
import com.github.tvbox.osc.util.SeasonTitle;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.SourceManager;
import com.github.tvbox.osc.util.SubtitleHelper;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.lzy.okgo.OkGo;
import com.orhanobut.hawk.Hawk;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import me.jessyan.autosize.utils.AutoSizeUtils;

import android.graphics.Paint;

/**
 * @author pj567
 * @date :2020/12/22
 * @description:
 */

public class DetailActivity extends BaseActivity {
    private static final String STATE_FULL_WINDOWS = "detail_full_windows";
    /** v3.1.19 M4：stayDetail 下「用户是否已主动起播」需要跨配置变更/进程重建保留。 */
    private static final String STATE_PREVIEW_STARTED = "detail_preview_started";
    /** v3.1.33：旋转重建后保留用户已切换的线路/集数，避免被 intent 初始值覆盖。 */
    private static final String STATE_AUTO_PLAY_FLAG = "detail_auto_play_flag";
    private static final String STATE_AUTO_PLAY_INDEX = "detail_auto_play_index";
    private static final String DETAIL_FALLBACK_SEARCH_TAG = "detail_fallback_search";
    public static final String EXTRA_DETAIL_FALLBACK_CANDIDATES = "detailFallbackCandidates";
    /** v3.1.33：由 HistoryDirectPlay 从历史直达全屏播放（原 v3.1.0 生产方为 WorkDetailActivity）。 */
    public static final String EXTRA_AUTO_PLAY = "autoPlay";
    public static final String EXTRA_AUTO_PLAY_FLAG = "autoPlayFlag";
    public static final String EXTRA_AUTO_PLAY_INDEX = "autoPlayIndex";
    /** v3.1.33：严格锁定原片源，禁止跨源 fallback / 自动换源（历史直达入口置 true）。 */
    public static final String EXTRA_STRICT_ORIGINAL_SOURCE = "strictOriginalSource";
    /**
     * v3.1.3：来自 WorkDetailActivity 右栏的直接起播（返回直达简介页、禁自动换源、失败提示并返回）。
     *
     * @deprecated v3.1.17 起简介页右栏不再自动起播（统一进原版详情页），已无生产方；
     * 常量保留仅供 {@code PlayFragment} 读取（其 {@code fromWorkDetail} 恒为 false，走原版分支）。
     */
    @Deprecated
    public static final String EXTRA_FROM_WORK_DETAIL = "fromWorkDetail";
    /**
     * v3.1.19：只做「停留查看」——来自简介页右栏 / 原版源站搜索结果点击时置 true。
     * 此时<b>不自动播放任何一集</b>：不创建/不启动 PlayFragment、不自动起播、不进全屏，
     * 小窗预览保持静态占位（海报）；用户自己点线路/选集后才按 showPreview 行为播放。
     */
    public static final String EXTRA_STAY_DETAIL = "stayDetail";
    /** v3.1.21：简介页透传的跨片源续播锚点（TMDB id / 年份 / 季号）。 */
    public static final String EXTRA_CANON_TMDB_ID = "canonTmdbId";
    public static final String EXTRA_CANON_YEAR = "canonYear";
    public static final String EXTRA_CANON_SEASON = "canonSeason";
    /** v3.1.25：简介页媒体类型（movie/tv），用于换源候选过滤与 canon 锚点校验。 */
    public static final String EXTRA_CANON_MEDIA_TYPE = "canonMediaType";
    private long canonTmdbId;
    private int canonYear;
    private int canonSeason;
    private String canonMediaType = "";
    /** v3.1.25：初始 intent 的权威片名/年份锚点，用于换源后检测是否串到另一部作品。 */
    private String canonAnchorTitle = "";
    private int canonAnchorYear;
    private boolean stayDetail = false;
    /**
     * v3.1.19：stayDetail 下用户是否已主动起播。起播后恢复原版 showPreview 行为
     * （开 → 小窗播；关 → 全屏）。
     */
    private boolean previewStarted = false;
    /** v3.1.33：onCreate 保存的重建状态，供 readIntentFlags 读取旋转后的线路/集数。 */
    private Bundle restoredInstanceState = null;
    private boolean autoPlayPending = false;
    private String autoPlayFlag = "";
    private int autoPlayIndex = 0;
    private boolean strictOriginalSource = false;
    private static final int DETAIL_FALLBACK_MAX_SEARCH = 20;
    private static final long DETAIL_FALLBACK_SEARCH_TIMEOUT_MS = 8000L;
    /**
     * v3.1.18：带季片名每个源会发「原词 + 基名」两个变体请求，批次超时按本批最大变体数放大
     * （无季批次仍为 1，不拖慢原有节奏）；上限 {@link #DETAIL_FALLBACK_MAX_VARIANTS}。
     */
    private static final int DETAIL_FALLBACK_MAX_VARIANTS = 2;
    private static final long DETAIL_FALLBACK_DETAIL_TIMEOUT_MS = 6000L;
    private LinearLayout llLayout;
    private FragmentContainerView llPlayerFragmentContainer;
    private View llPlayerFragmentContainerBlock;
    private View llPlayerPlace;
    private PlayFragment playFragment = null;
    private View thumbContainer;
    private ImageView ivThumb;
    private TextView tvName;
    private TextView tvYear;
    private TextView tvSite;
    private TextView tvArea;
    private TextView tvLang;
    private TextView tvType;
    private TextView tvActor;
    private TextView tvDirector;
    private TextView tvPlayUrl;
    private TextView tvDes;
    private TextView tvPlay;
//    private TextView tvSort;
    private TextView tvDesc;
    private TextView tvSeriesSort;
    private TextView tvQuickSearch;
    private TextView tvChangeSource;
    private TextView tvCollect;
    private TvRecyclerView mGridViewFlag;
    private TvRecyclerView mGridViewQuality;
    private TvRecyclerView mGridView;
    private TvRecyclerView mSeriesGroupView;
    private LinearLayout mEmptyPlayList;
    private LinearLayout tvSeriesGroup;
    private SourceViewModel sourceViewModel;
    private Movie.Video mVideo;
    private VodInfo vodInfo;
    private SeriesFlagAdapter seriesFlagAdapter;
    private BaseQuickAdapter<String, BaseViewHolder> qualityAdapter;
    private BaseQuickAdapter<String, BaseViewHolder> seriesGroupAdapter;
    private SeriesAdapter seriesAdapter;
    public String vodId;
    public String sourceKey;
    public String firstsourceKey;
    private boolean fromCollect;
    boolean seriesSelect = false;
    private View seriesFlagFocus = null;
    private boolean isReverse;
    private String preFlag="";
    private VodInfo.VodSeries routeSwitchSeries;
    private boolean firstReverse;
    private V7GridLayoutManager mGridViewLayoutMgr = null;
    private HashMap<String, String> mCheckSources = null;
    private final ArrayList<String> seriesGroupOptions = new ArrayList<>();
    private final ArrayList<String> qualityOptions = new ArrayList<>();
    private View currentSeriesGroupView;
    private int selectedSeriesGroupPosition;
    private int GroupCount;
    private int qualityPosition;
    // 左上小窗预览开关：v3.1.17 起统一跟随 SHOW_PREVIEW 设置（默认开），由 readIntentFlags() 在 initView 之前赋值
    boolean showPreview = true;

    private LinearSmoothScroller smoothScroller;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        restoredInstanceState = savedInstanceState;
        if (savedInstanceState != null) {
            fullWindows = savedInstanceState.getBoolean(STATE_FULL_WINDOWS, false);
            // v3.1.19 M4：previewStarted 一并还原（未保存过旧状态时默认为 false，stayDetail 语义安全）
            previewStarted = savedInstanceState.getBoolean(STATE_PREVIEW_STARTED, false);
        }
        super.onCreate(savedInstanceState);
    }

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_detail;
    }

    @Override
    protected void init() {
        EventBus.getDefault().register(this);
        // intent 标记必须在 initView 之前读取（showPreview 由 readIntentFlags() 统一赋值）
        readIntentFlags();
        initView();
        initViewModel();
        initData();
    }

    /**
     * 读取 intent 标记：autoPlay 三字段（v3.1.33 起由 {@link HistoryDirectPlay} 恢复为生产方，
     * 用于历史「继续播放」直达原片源全屏起播；{@code applyAutoPlayOverride} 负责校验线路存活）
     * 与 {@link #EXTRA_STRICT_ORIGINAL_SOURCE}（严格锁定原片源，禁止跨源 fallback）。
     * <p>v3.1.33：旋转重建时优先使用 {@code onSaveInstanceState} 保存的用户当前线路/集数，
     * 避免 intent 中的初始值覆盖旋转前已切换的线路/集数。</p>
     * <p>v3.1.17：原版详情页恢复 —— {@code showPreview} 统一跟随 {@code HawkConfig.SHOW_PREVIEW}（默认开），
     * 不再由「来自简介页」推导选择页形态。</p>
     */
    private void readIntentFlags() {
        Intent intent = getIntent();
        Bundle bundle = intent == null ? null : intent.getExtras();
        if (bundle != null) {
            autoPlayPending = bundle.getBoolean(EXTRA_AUTO_PLAY, false);
            strictOriginalSource = bundle.getBoolean(EXTRA_STRICT_ORIGINAL_SOURCE, false);
            // v3.1.19：来自简介页 / 源站搜索结果的「不自动播放」标记（其它入口无此标记，行为不变）
            stayDetail = bundle.getBoolean(EXTRA_STAY_DETAIL, false);
            canonTmdbId = bundle.getLong(EXTRA_CANON_TMDB_ID, 0L);
            canonYear = bundle.getInt(EXTRA_CANON_YEAR, 0);
            canonSeason = bundle.getInt(EXTRA_CANON_SEASON, 0);
            String mt = bundle.getString(EXTRA_CANON_MEDIA_TYPE, "");
            canonMediaType = "tv".equals(mt) ? "tv" : ("movie".equals(mt) ? "movie" : "");
        } else {
            autoPlayPending = false;
            strictOriginalSource = false;
            stayDetail = false;
            canonTmdbId = 0L;
            canonYear = 0;
            canonSeason = 0;
            canonMediaType = "";
        }
        // v3.1.33：旋转态优先取已保存的当前线路/集数；否则取 intent 初始值
        if (restoredInstanceState != null && restoredInstanceState.containsKey(STATE_AUTO_PLAY_FLAG)) {
            autoPlayFlag = restoredInstanceState.getString(STATE_AUTO_PLAY_FLAG, "");
            autoPlayIndex = restoredInstanceState.getInt(STATE_AUTO_PLAY_INDEX, 0);
        } else {
            autoPlayFlag = bundle == null ? "" : bundle.getString(EXTRA_AUTO_PLAY_FLAG, "");
            autoPlayIndex = bundle == null ? 0 : bundle.getInt(EXTRA_AUTO_PLAY_INDEX, 0);
        }
        // v3.1.33：已消费重建状态，及时释放整个 saved Bundle 引用
        restoredInstanceState = null;
        showPreview = Hawk.get(HawkConfig.SHOW_PREVIEW, true);
        // v3.1.19 M4：stayDetail 且尚未主动起播时，不存在可全屏的播放器；忽略残留的 fullWindows 恢复值
        if (stayDetail && fullWindows && !previewStarted) {
            fullWindows = false;
        }
    }

    /**
     * v3.1.19：小窗区域是否展示。
     * stayDetail 且用户尚未主动起播 → 不展示播放器容器（改为静态海报占位，避免出现自动起播）。
     */
    private boolean previewAreaVisible() {
        return showPreview && (!stayDetail || previewStarted);
    }

    private void initView() {
        llLayout = findViewById(R.id.llLayout);
        llPlayerPlace = findViewById(R.id.previewPlayerPlace);
        llPlayerFragmentContainer = findViewById(R.id.previewPlayer);
        llPlayerFragmentContainerBlock = findViewById(R.id.previewPlayerBlock);
        applyPreviewRoundCorners();
        thumbContainer = findViewById(R.id.thumbContainer);
        ivThumb = findViewById(R.id.ivThumb);
        applyThumbPreviewStyle();
        tvName = findViewById(R.id.tvName);
        tvYear = findViewById(R.id.tvYear);
        tvSite = findViewById(R.id.tvSite);
        tvArea = findViewById(R.id.tvArea);
        tvLang = findViewById(R.id.tvLang);
        tvType = findViewById(R.id.tvType);
        tvActor = findViewById(R.id.tvActor);
        tvDirector = findViewById(R.id.tvDirector);
        tvPlayUrl = findViewById(R.id.tvPlayUrl);
        tvDes = findViewById(R.id.tvDes);
        tvPlay = findViewById(R.id.tvPlay);
//        tvSort = findViewById(R.id.tvSort);
        tvDesc = findViewById(R.id.tvDesc);
        tvSeriesSort = findViewById(R.id.mSeriesSortTv);
        tvCollect = findViewById(R.id.tvCollect);
        tvQuickSearch = findViewById(R.id.tvQuickSearch);
        tvChangeSource = findViewById(R.id.tvChangeSource);
        mEmptyPlayList = findViewById(R.id.mEmptyPlaylist);
        mGridView = findViewById(R.id.mGridView);
        mGridView.setHasFixedSize(false);
        this.mGridViewLayoutMgr = new V7GridLayoutManager(this.mContext, 6);
        mGridView.setLayoutManager(this.mGridViewLayoutMgr);
//        mGridView.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));

        smoothScroller = new LinearSmoothScroller(mContext) {
            @Override
            protected float calculateSpeedPerPixel(DisplayMetrics displayMetrics) {
                return 100f / displayMetrics.densityDpi;
            }
            @Override
            public PointF computeScrollVectorForPosition(int targetPosition) {
                return mGridViewLayoutMgr.computeScrollVectorForPosition(targetPosition);
            }
        };

        seriesAdapter = new SeriesAdapter(this.mGridViewLayoutMgr);
        mGridView.setAdapter(seriesAdapter);
        mGridViewFlag = findViewById(R.id.mGridViewFlag);
        mGridViewFlag.setHasFixedSize(true);
        mGridViewFlag.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));
        seriesFlagAdapter = new SeriesFlagAdapter();
        mGridViewFlag.setAdapter(seriesFlagAdapter);
        mGridViewQuality = findViewById(R.id.mGridViewQuality);
        mGridViewQuality.setHasFixedSize(true);
        mGridViewQuality.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));
        qualityAdapter = new BaseQuickAdapter<String, BaseViewHolder>(R.layout.item_series_flag, qualityOptions) {
            @Override
            protected void convert(BaseViewHolder helper, String item) {
                helper.setText(R.id.tvSeriesFlag, item);
                helper.getView(R.id.tvSeriesFlagSelect).setVisibility(helper.getLayoutPosition() == qualityPosition ? View.VISIBLE : View.GONE);
                helper.itemView.setNextFocusUpId(tvSeriesGroup.getVisibility() == View.VISIBLE ? R.id.mSeriesSortTv : R.id.mGridViewFlag);
                helper.itemView.setNextFocusDownId(R.id.mGridView);
            }
        };
        mGridViewQuality.setAdapter(qualityAdapter);
        mGridViewQuality.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {
                if (playFragment == null) return;
                if (position == qualityPosition) {
                    // v3.1.19 M4：stayDetail 未起播时无播放器实例，getPlayer() 需判空
                    if (showPreview && !fullWindows && playFragment.getPlayer() != null
                            && playFragment.getPlayer().isPlaying()) enterFullPreview();
                    return;
                }
                if (playFragment.selectQuality(position)) {
                    qualityPosition = position;
                    qualityAdapter.notifyDataSetChanged();
                }
            }
        });
        isReverse = false;
        firstReverse = false;
        preFlag = "";
        if (showPreview) {
            // v3.1.19：stayDetail 未起播时不预先创建 PlayFragment（否则进入即起播）
            if (!stayDetail) ensurePlayFragment();
            // v3.1.19 M4：进程重建时 FragmentManager 已自动还原 PlayFragment，这里补回字段引用，
            // 避免 playFragment == null 导致后续判空分支误判（原版行为不变）
            if (playFragment == null) {
                androidx.fragment.app.Fragment restored =
                        getSupportFragmentManager().findFragmentById(R.id.previewPlayer);
                if (restored instanceof PlayFragment) playFragment = (PlayFragment) restored;
            }
            tvPlay.setText(stayDetail && !previewStarted ? "播放" : "全屏");
        }
        llPlayerFragmentContainerBlock.setFocusable(previewAreaVisible());

        mSeriesGroupView = findViewById(R.id.mSeriesGroupView);
        tvSeriesGroup = findViewById(R.id.mSeriesGroupTv);
        mSeriesGroupView.setHasFixedSize(true);
        mSeriesGroupView.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));
        seriesGroupAdapter = new BaseQuickAdapter<String, BaseViewHolder>(R.layout.item_series_flag, seriesGroupOptions) {
            @Override
            protected void convert(BaseViewHolder helper, String item) {
                TextView tvSeries = helper.getView(R.id.tvSeriesFlag);
                tvSeries.setText(item);
                helper.getView(R.id.tvSeriesFlagSelect).setVisibility(helper.getLayoutPosition() == selectedSeriesGroupPosition ? View.VISIBLE : View.GONE);
                helper.itemView.setNextFocusUpId(R.id.mGridViewFlag);
                if (helper.getLayoutPosition() == getData().size() - 1) {
                    helper.itemView.setId(View.generateViewId());
                    helper.itemView.setNextFocusRightId(helper.itemView.getId());
                }else {
                    helper.itemView.setNextFocusRightId(View.NO_ID);
                }
            }
        };
        mSeriesGroupView.setAdapter(seriesGroupAdapter);

        llPlayerFragmentContainerBlock.setOnClickListener(v -> {
            // v3.1.19：stayDetail 未起播时点小窗区域 = 用户主动起播（按 showPreview 决定形态）
            if (stayDetail && !previewStarted) {
                jumpToPlay();
                return;
            }
            enterFullPreview();
            if (firstReverse) {
                jumpToPlay();
                firstReverse=false;
            }
        });

        tvPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                // v3.1.19：stayDetail 尚未起播时，点「播放」= 用户主动起播（不自动进全屏）
                if (stayDetail && !previewStarted) {
                    jumpToPlay();
                    return;
                }
                if (showPreview) {
                    enterFullPreview();
                    if(firstReverse){
                        jumpToPlay();
                        firstReverse=false;
                    }
                } else {
                    jumpToPlay();
                }
            }
        });

        tvQuickSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startQuickSearch();
                QuickSearchDialog quickSearchDialog = new QuickSearchDialog(DetailActivity.this);
                EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_QUICK_SEARCH, quickSearchData));
                EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_QUICK_SEARCH_WORD, quickSearchWord));
                quickSearchDialog.show();
                if (pauseRunnable != null && pauseRunnable.size() > 0) {
                    searchExecutorService = Executors.newFixedThreadPool(5);
                    for (Runnable runnable : pauseRunnable) {
                        searchExecutorService.execute(runnable);
                    }
                    pauseRunnable.clear();
                    pauseRunnable = null;
                }
                quickSearchDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        try {
                            if (searchExecutorService != null) {
                                pauseRunnable = searchExecutorService.shutdownNow();
                                searchExecutorService = null;
                            }
                        } catch (Throwable th) {
                            th.printStackTrace();
                        }
                    }
                });
            }
        });
        tvChangeSource.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                startDetailFallbackFromMenu();
            }
        });
        tvCollect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = tvCollect.getText().toString();
                if ("加入收藏".equals(text)) {
                    RoomDataManger.insertVodCollect(sourceKey, vodInfo);
                    Toast.makeText(DetailActivity.this, "已加入收藏夹", Toast.LENGTH_SHORT).show();
                    tvCollect.setText("取消收藏");
                } else {
                    RoomDataManger.deleteVodCollect(sourceKey, vodInfo);
                    Toast.makeText(DetailActivity.this, "已移除收藏夹", Toast.LENGTH_SHORT).show();
                    tvCollect.setText("加入收藏");
                }
            }
        });
        tvPlayUrl.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                //获取剪切板管理器
                ClipboardManager cm = (ClipboardManager)getSystemService(mContext.CLIPBOARD_SERVICE);
                //设置内容到剪切板
                cm.setPrimaryClip(ClipData.newPlainText(null, tvPlayUrl.getText().toString().replace("播放地址：","")));
                Toast.makeText(DetailActivity.this, "已复制", Toast.LENGTH_SHORT).show();
            }
        });


        tvSeriesSort.setOnClickListener(new View.OnClickListener() {
            @SuppressLint("NotifyDataSetChanged")
            @Override
            public void onClick(View v) {
                if (vodInfo != null && vodInfo.seriesMap.size() > 0) {
                    vodInfo.reverseSort = !vodInfo.reverseSort;
                    isReverse = !isReverse;
                    tvSeriesSort.setText(isReverse?"倒序":"正序");
                    vodInfo.reverse();
                    if (vodInfo.playIndex >= 0) {
                        vodInfo.playIndex=(vodInfo.seriesMap.get(vodInfo.playFlag).size()-1)-vodInfo.playIndex;
                    }
                    firstReverse = !firstReverse;
                    setSeriesGroupOptions();
                    seriesAdapter.notifyDataSetChanged();

                    if (vodInfo.playIndex >= 0) customSeriesScrollPos(vodInfo.playIndex);
                    if(currentSeriesGroupView != null) {
                        TextView txtView = currentSeriesGroupView.findViewById(R.id.tvSeriesFlag);
                        txtView.setTextColor(Color.WHITE);
                    }
                }
            }
        });
        tvDesc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        FastClickCheckUtil.check(v);
                        DescDialog dialog = new DescDialog(mContext);
                        dialog.setDescribe(removeHtmlTag(mVideo.des));
                        dialog.show();
                    }
                });
            }
        });

        mGridView.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
                seriesSelect = false;
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
                seriesSelect = true;
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {
            }
        });
        mGridViewFlag.setOnItemListener(new TvRecyclerView.OnItemListener() {
            private void refresh(View itemView, int position) {
                String newFlag = seriesFlagAdapter.getData().get(position).name;
                if (vodInfo != null && !vodInfo.playFlag.equals(newFlag)) {
                    String oldFlag = vodInfo.playFlag;
                    int oldIndex = vodInfo.playIndex;
                    VodInfo.VodSeries currentSeries = getPlayingSeries(previewVodInfo, previewVodInfo == null ? null : previewVodInfo.playFlag);
                    List<VodInfo.VodSeries> oldSeriesList = vodInfo.seriesMap.get(oldFlag);
                    if (currentSeries == null && previewVodInfo == null && oldIndex >= 0 && oldSeriesList != null && !oldSeriesList.isEmpty()) {
                        int safeOldIndex = Math.max(0, Math.min(oldIndex, oldSeriesList.size() - 1));
                        currentSeries = oldSeriesList.get(safeOldIndex);
                    }
                    if (currentSeries == null) {
                        currentSeries = routeSwitchSeries;
                    }
                    for (int i = 0; i < vodInfo.seriesFlags.size(); i++) {
                        VodInfo.VodSeriesFlag flag = vodInfo.seriesFlags.get(i);
                        if (flag.name.equals(oldFlag)) {
                            flag.selected = false;
                            View oldItemView = mGridViewFlag.getLayoutManager().findViewByPosition(i);
                            if (oldItemView != null) oldItemView.findViewById(R.id.tvSeriesFlagSelect).setVisibility(View.GONE);
                            break;
                        }
                    }
                    VodInfo.VodSeriesFlag flag = vodInfo.seriesFlags.get(position);
                    flag.selected = true;
                    itemView.findViewById(R.id.tvSeriesFlagSelect).setVisibility(View.VISIBLE);
                    // clean pre flag select status
                    if (oldSeriesList != null && oldIndex >= 0 && oldSeriesList.size() > oldIndex) {
                        oldSeriesList.get(oldIndex).selected = false;
                    }
                    vodInfo.playFlag = newFlag;
                    List<VodInfo.VodSeries> newSeriesList = vodInfo.seriesMap.get(newFlag);
                    if (newSeriesList != null && !newSeriesList.isEmpty()) {
                        vodInfo.playIndex = findMatchingEpisodeIndex(currentSeries, newSeriesList);
                        for (VodInfo.VodSeries series : newSeriesList) {
                            series.selected = false;
                        }
                        if (vodInfo.playIndex >= 0) {
                            newSeriesList.get(vodInfo.playIndex).selected = true;
                            routeSwitchSeries = newSeriesList.get(vodInfo.playIndex);
                        } else if (currentSeries != null) {
                            routeSwitchSeries = currentSeries;
                        }
                    }
                    refreshList();
                }
                seriesFlagFocus = itemView;
            }

            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
//                seriesSelect = false;
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
                refresh(itemView, position);
//                if(isReverse)vodInfo.reverse();
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {
                refresh(itemView, position);
//                if(isReverse)vodInfo.reverse();
            }
        });
        seriesAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                if (vodInfo != null && vodInfo.seriesMap.get(vodInfo.playFlag).size() > 0) {
                    boolean reload = false;
                    for (int j = 0; j < vodInfo.seriesMap.get(vodInfo.playFlag).size(); j++) {
                        seriesAdapter.getData().get(j).selected = false;
                        seriesAdapter.notifyItemChanged(j);
                    }
                    //解决倒叙不刷新
                    if (vodInfo.playIndex != position) {
                        seriesAdapter.getData().get(position).selected = true;
                        seriesAdapter.notifyItemChanged(position);
                        vodInfo.playIndex = position;
                        routeSwitchSeries = seriesAdapter.getData().get(position);

                        reload = true;
                    }
                    //解决当前集不刷新的BUG
                    if (!preFlag.isEmpty() && !vodInfo.playFlag.equals(preFlag)) {
                        reload = true;
                    }
                    boolean isCurrentPlaying = !showPreview || isCurrentPreviewPlaying(position);
                    if (showPreview && !isCurrentPlaying) {
                        reload = true;
                    }

                    seriesAdapter.getData().get(vodInfo.playIndex).selected = true;
                    seriesAdapter.notifyItemChanged(vodInfo.playIndex);
                    //选集全屏 想选集不全屏的注释下面一行
                    // v3.1.19 M4：stayDetail 下 playFragment 可能尚未创建（未起播），整段判空
                    boolean previewPlaying = playFragment != null && playFragment.getPlayer() != null
                            && playFragment.getPlayer().isPlaying();
                    if (showPreview && !fullWindows && previewVodInfo != null && TextUtils.equals(vodInfo.playFlag, previewVodInfo.playFlag) && (previewPlaying || isCurrentPlaying)) enterFullPreview();
                    if (!showPreview || reload) {
                        jumpToPlay();
                        firstReverse=false;
                    }
                }
            }
        });

        mSeriesGroupView.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
                TextView txtView = itemView.findViewById(R.id.tvSeriesFlag);
                txtView.setTextColor(Color.WHITE);
//                currentSeriesGroupView = null;
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
                selectSeriesGroup(itemView, position);
                if (vodInfo != null && vodInfo.seriesMap.get(vodInfo.playFlag).size() > 0) {
                    int targetPos = position * GroupCount;
//                    mGridView.smoothScrollToPosition(targetPos);
                    customSeriesScrollPos(targetPos);
                }
                currentSeriesGroupView = itemView;
                currentSeriesGroupView.isSelected();
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) { }
        });
        tvSeriesSort.setOnFocusChangeListener((view, hasFocus) -> {
            if (hasFocus) {
                if (vodInfo != null && Objects.requireNonNull(vodInfo.seriesMap.get(vodInfo.playFlag)).size() > 0) {
                    int firstVisible = mGridView.getFirstVisiblePosition();
                    int lastVisible = mGridView.getLastVisiblePosition();
                    if (vodInfo.playIndex >= 0 && (vodInfo.playIndex < firstVisible || vodInfo.playIndex > lastVisible)) {
                        customSeriesScrollPos(vodInfo.playIndex);
                    }
                }
            } else {
                tvSeriesSort.setTextColor(Color.WHITE);
            }
        });
        seriesGroupAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                selectSeriesGroup(view, position);
                if (vodInfo != null && vodInfo.seriesMap.get(vodInfo.playFlag).size() > 0) {
                    int targetPos =  position * GroupCount+1;

                    customSeriesScrollPos(targetPos);
                }
                if(currentSeriesGroupView != null) {
                    TextView txtView = currentSeriesGroupView.findViewById(R.id.tvSeriesFlag);
                    txtView.setTextColor(Color.WHITE);
                }
                currentSeriesGroupView = view;
                currentSeriesGroupView.isSelected();
            }
        });

        if (stayDetail) {
            // v3.1.19：stayDetail 初始焦点落选集网格（详情加载完成后再聚焦一次，见 focusStayDetailTarget）
            focusStayDetailTarget();
        } else if (showPreview) {
            llPlayerFragmentContainerBlock.requestFocus();
        } else {
            tvPlay.requestFocus();
        }
        setLoadSir(llLayout);
        if (fullWindows) {
            setFullPreview(true);
        }
        // v3.1.19 N5：stayDetail 进入瞬间就把小窗切成静态海报占位（不等详情回调），避免出现空白/延迟
        if (stayDetail) {
            applyStayDetailIdlePreview();
        }
    }

    //解决类似海贼王的超长动漫 焦点滚动失败的问题
    private void selectSeriesGroup(View selectedView, int position) {
        if (selectedSeriesGroupPosition == position) return;
        View previousView = mSeriesGroupView.getLayoutManager().findViewByPosition(selectedSeriesGroupPosition);
        if (previousView != null) previousView.findViewById(R.id.tvSeriesFlagSelect).setVisibility(View.GONE);
        selectedSeriesGroupPosition = position;
        selectedView.findViewById(R.id.tvSeriesFlagSelect).setVisibility(View.VISIBLE);
    }

    void customSeriesScrollPos(int targetPos)
    {
        if (targetPos < 0) return;
        mGridViewLayoutMgr.scrollToPositionWithOffset(targetPos>10?targetPos - 10:0, 0);
        mGridView.postDelayed(() -> {
            this.smoothScroller.setTargetPosition(targetPos);
            mGridViewLayoutMgr.startSmoothScroll(smoothScroller);
            mGridView.smoothScrollToPosition(targetPos);
        }, 50);
    }

    private void initCheckedSourcesForSearch() {
        mCheckSources = SearchHelper.getSourcesForSearch();
    }

    /**
     * v3.1.33：应用 {@link HistoryDirectPlay} 传入的 autoPlay 线路/集数覆盖
     * （原 v3.1.0 生产方为 WorkDetailActivity）。
     *
     * <p>审查 S6 / I13：</p>
     * <ul>
     *   <li>详情为空/无剧集时<b>不消费</b> pending，等后续有效 detailResult 再尝试；</li>
     *   <li>autoPlayFlag 为空时不覆盖 {@code vodInfo.playFlag}（沿用历史恢复或首线路），直接返回 true；</li>
     *   <li>指定了 autoPlayFlag 但该线路已不存在：非 strict 入口返回 false（不静默播默认线路/第 1 集），
     *       并消费 pending；v3.1.35 strict 入口回退到 {@code seriesMap} 首线路并仍返回 true 全屏起播，
     *       按旧线路 playNote/旧序号在新线路中定位同名/同序号分集并迁移进度键，绝不换 {@code sourceKey}、
     *       绝不退回选集/简介停留态；</li>
     *   <li>成功后只消费一次。</li>
     * </ul>
     *
     * @return true 表示本次详情加载需要自动全屏起播
     */
    private boolean applyAutoPlayOverride(VodInfo record) {
        if (!autoPlayPending) return false;
        if (vodInfo == null || vodInfo.seriesMap == null || vodInfo.seriesMap.isEmpty()) {
            // 保留 pending，等有效详情回调再判断
            return false;
        }
        autoPlayPending = false;
        if (!TextUtils.isEmpty(autoPlayFlag)) {
            if (!vodInfo.seriesMap.containsKey(autoPlayFlag)) {
                if (strictOriginalSource) {
                    // v3.1.35 M2/S3：源站线路名变更时同站内回退首线路并全屏续播，
                    // 按旧线路 playNote（旧 seriesName）或旧序号定位新分集，避免 ProgressKey.build 的 entry 漂移
                    String firstFlag = firstSeriesFlag();
                    List<VodInfo.VodSeries> newList = firstFlag == null ? null : vodInfo.seriesMap.get(firstFlag);
                    if (newList == null || newList.isEmpty()) {
                        autoPlayFlag = "";
                        autoPlayIndex = 0;
                        return false;
                    }
                    int oldIndex = Math.max(autoPlayIndex, 0);
                    String oldPlayNote = record == null || record.playNote == null ? "" : record.playNote;
                    VodInfo oldVodInfo = buildStrictOldVodInfo(autoPlayFlag, oldIndex, oldPlayNote);
                    int matchedIndex = findMatchingEpisodeIndex(
                            new VodInfo.VodSeries(oldPlayNote, ""), newList);
                    int newIndex = matchedIndex >= 0
                            ? matchedIndex
                            : Math.max(0, Math.min(oldIndex, newList.size() - 1));
                    vodInfo.playFlag = firstFlag;
                    vodInfo.playIndex = newIndex;
                    migrateStrictFallbackProgress(oldVodInfo, autoPlayFlag, oldIndex, firstFlag, newIndex);
                    autoPlayFlag = "";
                    autoPlayIndex = 0;
                    return true;
                }
                autoPlayFlag = "";
                autoPlayIndex = 0;
                return false;
            }
            vodInfo.playFlag = autoPlayFlag;
            vodInfo.playIndex = Math.max(autoPlayIndex, 0);
        }
        autoPlayFlag = "";
        autoPlayIndex = 0;
        return true;
    }

    /** v3.1.35 S3：返回 {@code seriesMap} 首线路（LinkedHashMap 首键稳定），无线路返回 null。 */
    private String firstSeriesFlag() {
        if (vodInfo == null || vodInfo.seriesMap == null || vodInfo.seriesMap.isEmpty()) return null;
        for (String flag : vodInfo.seriesMap.keySet()) {
            return flag;
        }
        return null;
    }

    /** 仅用于 strict 线路失配回退：以历史 playNote 还原旧线路的 seriesName，供旧 ProgressKey 计算。 */
    private VodInfo buildStrictOldVodInfo(String oldFlag, int oldIndex, String oldEpisodeName) {
        VodInfo old = new VodInfo();
        old.sourceKey = vodInfo.sourceKey;
        old.id = vodInfo.id;
        old.name = vodInfo.name;
        old.year = vodInfo.year;
        old.canonTmdbId = canonTmdbId;
        old.canonYear = canonYear;
        old.canonSeason = canonSeason;
        old.canonMediaType = canonMediaType;
        old.seriesMap = new LinkedHashMap<>();
        List<VodInfo.VodSeries> oldList = new ArrayList<>();
        oldList.add(new VodInfo.VodSeries(oldEpisodeName, ""));
        old.seriesMap.put(oldFlag, oldList);
        return old;
    }

    /** 仅 strict 回退路径：把旧 ProgressKey 进度毫秒迁移到新 ProgressKey；失败静默忽略。 */
    private void migrateStrictFallbackProgress(VodInfo oldVodInfo, String oldFlag, int oldIndex,
                                               String newFlag, int newIndex) {
        try {
            String oldCanonKey = ProgressKey.build(oldVodInfo, oldFlag, oldIndex);
            String oldLegacyKey = ProgressKey.legacy(oldVodInfo, oldFlag, oldIndex);
            String newCanonKey = ProgressKey.build(vodInfo, newFlag, newIndex);
            if (TextUtils.isEmpty(newCanonKey) || TextUtils.equals(oldCanonKey, newCanonKey)) return;
            if (CacheManager.getCache(MD5.string2MD5(newCanonKey)) != null) return;
            Object old = CacheManager.getCache(MD5.string2MD5(oldCanonKey));
            if (old == null && !TextUtils.equals(oldCanonKey, oldLegacyKey)) {
                old = CacheManager.getCache(MD5.string2MD5(oldLegacyKey));
            }
            if (old instanceof Number) {
                long progress = ((Number) old).longValue();
                if (progress > 0) CacheManager.save(MD5.string2MD5(newCanonKey), progress);
            }
        } catch (Throwable ignored) {
            // 进度键迁移失败静默忽略，不影响 strict 全屏起播
        }
    }

    private List<Runnable> pauseRunnable = null;

    private void jumpToPlay() {
        if (vodInfo != null && vodInfo.seriesMap.get(vodInfo.playFlag).size() > 0) {
            // v3.1.19：用户主动起播（stayDetail 下点选集/线路/播放按钮）→ 恢复原版 showPreview 行为
            if (stayDetail && !previewStarted) {
                previewStarted = true;
                applyThumbPreviewStyle();
                llPlayerFragmentContainerBlock.setFocusable(showPreview);
                if (showPreview) tvPlay.setText("全屏");
            }
            preFlag = vodInfo.playFlag;
            //更新播放地址
            setTextShow(tvPlayUrl, "播放地址：", vodInfo.seriesMap.get(vodInfo.playFlag).get(vodInfo.playIndex).url);
            Bundle bundle = new Bundle();
            //保存历史
            insertVod(firstsourceKey, vodInfo);
        //   insertVod(sourceKey, vodInfo);
            bundle.putString("sourceKey", sourceKey);
//            bundle.putSerializable("VodInfo", vodInfo);
            App.getInstance().setVodInfo(vodInfo);
            if (showPreview) {
                ensurePlayFragment();
                if (stayDetail) {
                    // v3.1.19：stayDetail 用户主动起播后，把静态占位切回小窗播放器
                    llPlayerFragmentContainer.setVisibility(View.VISIBLE);
                    llPlayerFragmentContainerBlock.setVisibility(View.VISIBLE);
                }
                updatePreviewVodInfo();
                App.getInstance().setVodInfo(previewVodInfo);
                if (playFragment != null) playFragment.setData(bundle);
            } else {
                ensurePlayFragment();
                if (playFragment != null) playFragment.setData(bundle);
                enterFullPreview();
            }
        }
    }

    private void updatePreviewVodInfo() {
        if (previewVodInfo == null) {
            previewVodInfo = new VodInfo();
        }
        previewVodInfo.id = vodInfo.id;
        previewVodInfo.name = vodInfo.name;
        previewVodInfo.pic = vodInfo.pic;
        previewVodInfo.sourceKey = vodInfo.sourceKey;
        previewVodInfo.playNote = vodInfo.playNote;
        previewVodInfo.seriesFlags = vodInfo.seriesFlags;
        previewVodInfo.seriesMap = vodInfo.seriesMap;
        previewVodInfo.playerCfg = vodInfo.playerCfg;
        previewVodInfo.playFlag = vodInfo.playFlag;
        previewVodInfo.playIndex = vodInfo.playIndex;
        previewVodInfo.canonTmdbId = vodInfo.canonTmdbId;
        previewVodInfo.canonYear = vodInfo.canonYear;
        previewVodInfo.canonSeason = vodInfo.canonSeason;
        // v3.1.26：进度键命名空间同步到预览 VodInfo
        previewVodInfo.canonMediaType = vodInfo.canonMediaType;
    }

    @SuppressLint("NotifyDataSetChanged")
    void refreshList() {
        if (vodInfo.seriesMap.get(vodInfo.playFlag).size() <= vodInfo.playIndex) {
            vodInfo.playIndex = 0;
        }

        if (vodInfo.seriesMap.get(vodInfo.playFlag) != null) {
            boolean canSelect = true;
            for (int j = 0; j < vodInfo.seriesMap.get(vodInfo.playFlag).size(); j++) {
                if(vodInfo.seriesMap.get(vodInfo.playFlag).get(j).selected){
                    canSelect = false;
                    break;
                }
            }
            if(canSelect && vodInfo.playIndex >= 0 && vodInfo.playIndex < vodInfo.seriesMap.get(vodInfo.playFlag).size()) {
                vodInfo.seriesMap.get(vodInfo.playFlag).get(vodInfo.playIndex).selected = true;
            }
        }

        Paint pFont = new Paint();
//        pFont.setTypeface(Typeface.DEFAULT );
        Rect rect = new Rect();

        List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(vodInfo.playFlag);
        int listSize = list.size();
        int w = 1;
        for(int i =0; i < listSize; ++i){
            String name = list.get(i).name;
            pFont.getTextBounds(name, 0, name.length(), rect);
            if(w < rect.width()){
                w = rect.width();
            }
        }
        w += 32;
        int screenWidth = getWindowManager().getDefaultDisplay().getWidth()/3;
        int offset = screenWidth/w;
        if(offset <=2) offset =2;
        if(offset > 6) offset =6;
        mGridViewLayoutMgr.setSpanCount(offset);
        seriesAdapter.setNewData(vodInfo.seriesMap.get(vodInfo.playFlag));

        setSeriesGroupOptions();

        mGridView.postDelayed(new Runnable() {
            @Override
            public void run() {
//                mGridView.smoothScrollToPosition(vodInfo.playIndex);
                if (vodInfo.playIndex >= 0) customSeriesScrollPos(vodInfo.playIndex);
            }
        }, 100);
    }

    @SuppressLint("NotifyDataSetChanged")
    private void setSeriesGroupOptions(){
        List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(vodInfo.playFlag);
        int listSize = list.size();
        int offset = mGridViewLayoutMgr.getSpanCount();
        seriesGroupOptions.clear();
        GroupCount=(offset==3 || offset==6)?30:20;
        if(listSize>100 && listSize<=400)GroupCount=60;
        if(listSize>400)GroupCount=120;
        if(listSize > 1) {
            tvSeriesGroup.setVisibility(View.VISIBLE);
            int remainedOptionSize = listSize % GroupCount;
            int optionSize = listSize / GroupCount;

            for(int i = 0; i < optionSize; i++) {
                if(vodInfo.reverseSort)
//                    seriesGroupOptions.add(String.format("%d - %d", i * GroupCount + GroupCount, i * GroupCount + 1));
                    seriesGroupOptions.add(String.format("%d - %d", listSize - (i * GroupCount + 1)+1, listSize - (i * GroupCount + GroupCount)+1));
                else
                    seriesGroupOptions.add(String.format("%d - %d", i * GroupCount + 1, i * GroupCount + GroupCount));
            }
            if(remainedOptionSize > 0) {
                if(vodInfo.reverseSort)
//                    seriesGroupOptions.add(String.format("%d - %d", optionSize * GroupCount + remainedOptionSize, optionSize * GroupCount + 1));
                    seriesGroupOptions.add(String.format("%d - %d", listSize - (optionSize * GroupCount + 1)+1, listSize - (optionSize * GroupCount + remainedOptionSize)+1));
                else
                    seriesGroupOptions.add(String.format("%d - %d", optionSize * GroupCount + 1, optionSize * GroupCount + remainedOptionSize));
            }
//            if(vodInfo.reverseSort) Collections.reverse(seriesGroupOptions);

            selectedSeriesGroupPosition = Math.max(0, Math.min(vodInfo.playIndex / GroupCount, seriesGroupOptions.size() - 1));
            seriesGroupAdapter.notifyDataSetChanged();
        }else {
            tvSeriesGroup.setVisibility(View.GONE);
        }
        if (!mGridViewFlag.hasFocus()) seriesFlagAdapter.notifyDataSetChanged();
        mGridViewQuality.setNextFocusUpId(tvSeriesGroup.getVisibility() == View.VISIBLE ? R.id.mSeriesSortTv : R.id.mGridViewFlag);
    }

    private void updateQualityOptions(JSONObject result) {
        ArrayList<String> options = new ArrayList<>();
        try {
            Object value = result == null ? null : result.opt("url");
            JSONArray urls = value instanceof JSONArray ? (JSONArray) value : value instanceof String ? new JSONArray((String) value) : null;
            if (urls != null) for (int i = 0; i + 1 < urls.length(); i += 2) options.add(urls.optString(i));
        } catch (Throwable th) {
        }
        if (qualityOptions.equals(options)) {
            if (qualityPosition == 0) return;
            qualityPosition = 0;
            qualityAdapter.notifyDataSetChanged();
            return;
        }
        qualityOptions.clear();
        qualityOptions.addAll(options);
        qualityPosition = 0;
        boolean visible = showPreview && options.size() > 1;
        mGridViewQuality.setVisibility(visible ? View.VISIBLE : View.GONE);
        seriesFlagAdapter.notifyDataSetChanged();
        seriesAdapter.notifyDataSetChanged();
        qualityAdapter.setNewData(new ArrayList<>(qualityOptions));
        int up = tvSeriesGroup.getVisibility() == View.VISIBLE ? R.id.mSeriesSortTv : R.id.mGridViewFlag;
        int down = visible ? R.id.mGridViewQuality : R.id.mGridView;
        mGridViewQuality.setNextFocusUpId(up);
        mGridViewQuality.setNextFocusDownId(R.id.mGridView);
        tvSeriesSort.setNextFocusDownId(down);
        mSeriesGroupView.setNextFocusDownId(down);
    }

    private void setTextShow(TextView view, String tag, String info) {
        if (info == null || info.trim().isEmpty()) {
            view.setVisibility(View.GONE);
            return;
        }
        view.setVisibility(View.VISIBLE);
        view.setText(Html.fromHtml(getHtml(tag, info)));
    }

    private String removeHtmlTag(String info) {
        if (TextUtils.isEmpty(info))
            return "";
        String text = info.replaceAll("\\[a=cr:(?:\\{.*?\\}|\\[.*?\\])\\/](.*?)\\[\\/a]", "$1");
        text = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                ? Html.fromHtml(text, Html.FROM_HTML_MODE_LEGACY).toString()
                : Html.fromHtml(text).toString();
        return text.replaceAll("\\s", "");
    }

    private void applyPreviewRoundCorners() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        final float radius = getResources().getDimension(R.dimen.preview_player_radius);
        ViewOutlineProvider provider = new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        };
        llPlayerFragmentContainer.setClipToOutline(true);
        llPlayerFragmentContainer.setOutlineProvider(provider);
        llPlayerFragmentContainerBlock.setClipToOutline(true);
        llPlayerFragmentContainerBlock.setOutlineProvider(provider);
    }

    private void applyThumbPreviewStyle() {
        thumbContainer.setVisibility(showPreview ? View.GONE : View.VISIBLE);
        llPlayerPlace.setVisibility(showPreview ? View.VISIBLE : View.GONE);
        ivThumb.setVisibility(!showPreview ? View.VISIBLE : View.GONE);
        thumbContainer.setBackgroundResource(showPreview ? R.drawable.shape_detail_thumb_bg : R.drawable.shape_detail_thumb_idle_bg);
    }

    /**
     * v3.1.19：stayDetail 且用户尚未主动起播时的静态小窗占位 —— 显示海报缩略图，
     * 播放器容器与遮罩都隐藏（不创建/不启动 PlayFragment，不出现自动起播）。
     */
    private void applyStayDetailIdlePreview() {
        if (!stayDetail || previewStarted) return;
        llPlayerFragmentContainer.setVisibility(View.GONE);
        llPlayerFragmentContainerBlock.setVisibility(View.GONE);
        llPlayerFragmentContainerBlock.setFocusable(false);
        // 复用「无小窗」形态：海报缩略图占位，不占位 spacer 隐藏
        thumbContainer.setVisibility(View.VISIBLE);
        llPlayerPlace.setVisibility(View.GONE);
        ivThumb.setVisibility(View.VISIBLE);
        thumbContainer.setBackgroundResource(R.drawable.shape_detail_thumb_idle_bg);
        if (showPreview) tvPlay.setText("播放");
    }

    /**
     * v3.1.19：stayDetail 初始焦点 —— 优先选集网格（mGridView）首项；
     * 无选集时落线路 tab（mGridViewFlag）；两者都无则落「播放」按钮。
     */
    private void focusStayDetailTarget() {
        if (!stayDetail || mGridView == null) return;
        mGridView.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                boolean hasSeries = vodInfo != null && vodInfo.seriesMap != null
                        && !vodInfo.seriesMap.isEmpty()
                        && mGridView.getVisibility() == View.VISIBLE
                        && mGridView.getAdapter() != null && mGridView.getAdapter().getItemCount() > 0;
                if (hasSeries && mGridView.requestFocus()) return;
                if (mGridViewFlag != null && mGridViewFlag.getVisibility() == View.VISIBLE
                        && mGridViewFlag.getAdapter() != null
                        && mGridViewFlag.getAdapter().getItemCount() > 0
                        && mGridViewFlag.requestFocus()) {
                    return;
                }
                if (tvPlay != null && tvPlay.getVisibility() == View.VISIBLE) tvPlay.requestFocus();
            }
        });
    }

    private void setPreviewRoundClip(boolean enable) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        llPlayerFragmentContainer.setClipToOutline(enable);
        llPlayerFragmentContainerBlock.setClipToOutline(enable);
        llPlayerFragmentContainer.setBackgroundResource(enable ? R.drawable.preview_player_round : android.R.color.black);
    }


    private void initViewModel() {
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        sourceViewModel.detailResult.observe(this, new Observer<AbsXml>() {
            @Override
            public void onChanged(AbsXml absXml) {
                if (detailFallbackActive && !detailFallbackLoadingCandidate) {
                    return;
                }
                if (absXml != null && !TextUtils.isEmpty(absXml.sourceKey)
                        && !TextUtils.equals(absXml.sourceKey, sourceKey)
                        && !("push_fallback".equals(absXml.sourceKey) && "push_agent".equals(sourceKey))) {
                    return;
                }
                if (absXml != null && absXml.movie != null && absXml.movie.videoList != null && absXml.movie.videoList.size() > 0) {
                    boolean fallbackResult = detailFallbackLoadingCandidate;
                    if (detailFallbackLoadingCandidate) {
                        detailFallbackLoadingCandidate = false;
                        llLayout.removeCallbacks(detailFallbackDetailTimeout);
                    }
                    if (fallbackResult) {
                        SourceBean fallbackSource = ApiConfig.get().getSource(sourceKey);
                        String fallbackName = fallbackSource == null ? sourceKey : fallbackSource.getName();
                        Toast.makeText(DetailActivity.this, "站点切换至" + fallbackName, Toast.LENGTH_SHORT).show();
                    }
                    showSuccess();
                    if(!TextUtils.isEmpty(absXml.msg) && !absXml.msg.equals("数据列表")){
                        // v3.1.35 S2：strict 历史直达收到非空 msg 且带 videoList 时，禁止停留简介/空页
                        if (strictOriginalSource) {
                            resetDetailFallback();
                            Toast.makeText(DetailActivity.this, "原片源暂不可用，请稍后重试", Toast.LENGTH_SHORT).show();
                            finish();
                            return;
                        }
                        resetDetailFallback();
                        Toast.makeText(DetailActivity.this, absXml.msg, Toast.LENGTH_SHORT).show();
                        showEmpty();
                        return;
                    }
                    mVideo = absXml.movie.videoList.get(0);
                    mVideo.id = vodId;
                    if (TextUtils.isEmpty(mVideo.name))mVideo.name = vod_name;
                    if (TextUtils.isEmpty(mVideo.name))mVideo.name = "TVBox";
                    vodInfo = new VodInfo();
                    routeSwitchSeries = null;
                    if((mVideo.pic==null || mVideo.pic.isEmpty()) && !vod_picture.isEmpty()){
                        mVideo.pic=vod_picture;
                    }
                    vodInfo.setVideo(mVideo);
                    vodInfo.sourceKey = mVideo.sourceKey;
                    // v3.1.25：换源后若新 detail 与 canon 锚点明显冲突，重置 canon，禁止把 A 的 tmdbId 贴到 B
                    // v3.1.35：strict 历史直达禁止用源站详情重置历史权威 canon 锚点，否则 ProgressKey.build 漂移导致进度丢失
                    if (!strictOriginalSource) {
                        reconcileCanonAnchor(mVideo);
                    }
                    // v3.1.21：回写跨片源续播锚点，供 PlayFragment 生成规范进度键
                    vodInfo.canonTmdbId = canonTmdbId;
                    vodInfo.canonYear = canonYear;
                    vodInfo.canonSeason = canonSeason;
                    // v3.1.26：进度键命名空间（movie/tv 与同号 tmdbId 隔离）
                    vodInfo.canonMediaType = canonMediaType;
                    sourceKey = mVideo.sourceKey;

                    tvName.setText(mVideo.name);
                    SourceBean displaySource = ApiConfig.get().getSource(firstsourceKey);
                    if (displaySource == null) {
                        displaySource = ApiConfig.get().getSource(sourceKey);
                    }
                    setTextShow(tvSite, "来源：", displaySource == null ? "" : displaySource.getName());
                    setTextShow(tvYear, "年份：", mVideo.year == 0 ? "" : String.valueOf(mVideo.year));
                    setTextShow(tvArea, "地区：", mVideo.area);
                    setTextShow(tvLang, "语言：", mVideo.lang);
                    if (!firstsourceKey.equals(sourceKey)) {
                    	setTextShow(tvType, "类型：", "[" + ApiConfig.get().getSource(sourceKey).getName() + "] 解析");
                    } else {
                    	setTextShow(tvType, "类型：", mVideo.type);
                    }
                    setTextShow(tvActor, "演员：", removeHtmlTag(mVideo.actor));
                    setTextShow(tvDirector, "导演：", removeHtmlTag(mVideo.director));
                    setTextShow(tvDes, "内容简介：", removeHtmlTag(mVideo.des));
                    if (!TextUtils.isEmpty(mVideo.pic)) {
                        com.github.tvbox.osc.util.ImgUtil.load(DefaultConfig.checkReplaceProxy(mVideo.pic), ivThumb, AutoSizeUtils.mm2px(mContext, 10), AutoSizeUtils.mm2px(mContext, 300), AutoSizeUtils.mm2px(mContext, 400), mVideo.name);
                    } else {
                        ivThumb.setImageDrawable(com.github.tvbox.osc.util.ImgUtil.createTextDrawable(mVideo.name));
                    }

                    if (vodInfo.seriesMap != null && vodInfo.seriesMap.size() > 0) {
                        mGridViewFlag.setVisibility(View.VISIBLE);
                        mGridView.setVisibility(View.VISIBLE);
                        tvPlay.setVisibility(View.VISIBLE);
                        mEmptyPlayList.setVisibility(View.GONE);

                        VodInfo vodInfoRecord = RoomDataManger.getVodInfo(sourceKey, vodId);
                        // 读取历史记录
                        if (vodInfoRecord != null) {
                            vodInfo.playIndex = Math.max(vodInfoRecord.playIndex, 0);
                            vodInfo.playFlag = vodInfoRecord.playFlag;
                            vodInfo.playerCfg = vodInfoRecord.playerCfg;
                            vodInfo.reverseSort = vodInfoRecord.reverseSort;
                        } else {
                            vodInfo.playIndex = 0;
                            vodInfo.playFlag = null;
                            vodInfo.playerCfg = "";
                            vodInfo.reverseSort = false;
                        }

                        if (vodInfo.reverseSort) {
                            vodInfo.reverse();
                        }

                        if (vodInfo.playFlag == null || !vodInfo.seriesMap.containsKey(vodInfo.playFlag))
                            vodInfo.playFlag = firstSeriesFlag();

                        restoreDetailFallbackEpisode();
                        resetDetailFallback();
                        List<VodInfo.VodSeries> playingSeriesList = vodInfo.seriesMap.get(vodInfo.playFlag);
                        if (playingSeriesList == null || playingSeriesList.isEmpty()) {
                            handleNoPlayableDetail();
                            return;
                        }
                        // v3.1.33：命中 autoPlay 时在默认选 flag 之后、集数 clamp 之前覆盖线路/集数
                        boolean autoPlayNow = applyAutoPlayOverride(vodInfoRecord);
                        playingSeriesList = vodInfo.seriesMap.get(vodInfo.playFlag);
                        if (playingSeriesList == null || playingSeriesList.isEmpty()) {
                            handleNoPlayableDetail();
                            return;
                        }
                        vodInfo.playIndex = Math.max(0, Math.min(vodInfo.playIndex, playingSeriesList.size() - 1));

                        int flagScrollTo = 0;
                        for (int j = 0; j < vodInfo.seriesFlags.size(); j++) {
                            VodInfo.VodSeriesFlag flag = vodInfo.seriesFlags.get(j);
                            if (flag.name.equals(vodInfo.playFlag)) {
                                flagScrollTo = j;
                                flag.selected = true;
                            } else
                                flag.selected = false;
                        }
                        //设置播放地址
                        setTextShow(tvPlayUrl, "播放地址：", playingSeriesList.get(vodInfo.playIndex).url);
                        seriesFlagAdapter.setNewData(vodInfo.seriesFlags);
                        mGridViewFlag.scrollToPosition(flagScrollTo);

                        refreshList();
                        // v3.1.19：stayDetail 下不自动全屏、也不自动小窗起播（不创建/不启动 PlayFragment）
                        if (autoPlayNow && !stayDetail) {
                            // v3.1.0（审查 S6/I4）：先 jumpToPlay() 创建/绑定 PlayFragment，再进全屏；
                            // 不再把 previewPlayerBlock 置 VISIBLE（全屏后它会遮挡播放器并抢焦点）
                            jumpToPlay();
                            enterFullPreview();
                            toggleSubtitleTextSize();
                        } else if (previewAreaVisible()) {
                            jumpToPlay();
                            llPlayerFragmentContainer.setVisibility(View.VISIBLE);
                            llPlayerFragmentContainerBlock.setVisibility(View.VISIBLE);
                            toggleSubtitleTextSize();
                        }
                        if (stayDetail) {
                            // v3.1.19：小窗保持静态占位 + 初始焦点落选集网格
                            applyStayDetailIdlePreview();
                            focusStayDetailTarget();
                        }
                        // startQuickSearch();
                    } else {
                        mGridViewFlag.setVisibility(View.GONE);
                        mGridView.setVisibility(View.GONE);
                        tvSeriesGroup.setVisibility(View.GONE);
                        tvPlay.setVisibility(View.GONE);
                        mEmptyPlayList.setVisibility(View.VISIBLE);
                        // v3.1.19：无选集时 stayDetail 焦点落线路区/播放按钮
                        if (stayDetail) focusStayDetailTarget();
                        handleNoPlayableDetail();
                    }
                } else {
                    if (detailFallbackLoadingCandidate) {
                        detailFallbackLoadingCandidate = false;
                        detailFallbackDetailTimedOut = true;
                        llLayout.removeCallbacks(detailFallbackDetailTimeout);
                        loadNextDetailFallbackSource();
                        return;
                    }
                    handleEmptyDetail(absXml);
                }
            }
        });
        sourceViewModel.detailFallbackSearchResult.observe(this, new Observer<AbsXml>() {
            @Override
            public void onChanged(AbsXml absXml) {
                onDetailFallbackSearchResult(absXml);
            }
        });
    }

    private String getHtml(String label, String content) {
        if (content == null) {
            content = "";
        }
        return label + "<font color=\"#FFFFFF\">" + content + "</font>";
    }

    private String  vod_picture="";
    private String  vod_name="";
    private void initData() {
        Intent intent = getIntent();
        if (intent != null && intent.getExtras() != null) {
            Bundle bundle = intent.getExtras();
            vod_name=bundle.getString("title", "");
            vod_picture=bundle.getString("picture", "");
            // v3.1.25：锁定初始锚点（换源过程会改写 vod_name，不能用它校验 canon）
            canonAnchorTitle = vod_name == null ? "" : vod_name.trim();
            canonAnchorYear = canonYear;
            fromCollect = bundle.getBoolean("collect", false);
            Object fallbackCandidates = bundle.getSerializable(EXTRA_DETAIL_FALLBACK_CANDIDATES);
            if (fallbackCandidates instanceof ArrayList) {
                cacheDetailFallbackCandidates(vod_name, (ArrayList<Movie.Video>) fallbackCandidates);
            }
            // v3.1.33：autoPlay 三字段（历史直达起播）与 showPreview 已由 readIntentFlags() 统一读取
            loadDetail(bundle.getString("id", null), bundle.getString("sourceKey", ""));
        }
    }

    private void loadDetail(String vid, String key) {
        loadDetail(vid, key, false);
    }

    private void loadDetail(String vid, String key, boolean fallback) {
        if (!fallback) {
            resetDetailFallback();
        }
        vodId = vid;
        sourceKey = key;
        firstsourceKey = key;
        if (TextUtils.isEmpty(vid) || vid.startsWith("msearch:") || ApiConfig.get().getSource(sourceKey) == null) {
            handleNoPlayableDetail();
            return;
        }
        if (!fallback) {
            showLoading();
        }
        if (fallback && detailFallbackActive) {
            llLayout.removeCallbacks(detailFallbackDetailTimeout);
            llLayout.postDelayed(detailFallbackDetailTimeout, DETAIL_FALLBACK_DETAIL_TIMEOUT_MS);
        }
        sourceViewModel.getDetail(sourceKey, vodId, fallback && detailFallbackActive);
        boolean isVodCollect = RoomDataManger.isVodCollect(sourceKey, vodId);
        if (isVodCollect) {
            tvCollect.setText("取消收藏");
        } else {
            tvCollect.setText("加入收藏");
        }
    }

    /**
     * v3.1.17：原版详情页恢复后的兼容桩 —— 简介页右栏不再自动起播，本回调恒返回 false
     * （{@code PlayFragment} 在所有线路均失败时调用；返回 false 表示由 PlayFragment 走原版提示逻辑）。
     */
    public boolean handlePlaybackTerminalFailure(String reason) {
        return false;
    }

    private void handleEmptyDetail(AbsXml data) {
        // v3.1.35：strict 历史直达详情为空时统一提示原片源不可用并返回，绝不跨源兜底
        if (strictOriginalSource) {
            resetDetailFallback();
            Toast.makeText(this, "原片源暂不可用，请稍后重试", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        boolean shouldFinish = data != null && !TextUtils.isEmpty(data.msg);
        if (shouldFinish || fromCollect) {
            resetDetailFallback();
            if (shouldFinish) {
                Toast.makeText(this, data.msg, Toast.LENGTH_SHORT).show();
            }
            finish();
            return;
        }
        handleNoPlayableDetail();
    }

    private void handleNoPlayableDetail() {
        // v3.1.33：历史直达严格锁定原片源，失败即提示并返回，绝不跨源 fallback
        if (strictOriginalSource) {
            Toast.makeText(this, "原片源暂不可用，请稍后重试", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if (detailFallbackActive) {
            detailFallbackLoadingCandidate = false;
            loadNextDetailFallbackSource();
            return;
        }
        startDetailFallback();
    }

    public boolean startDetailFallbackAfterLinesExhausted() {
        return startDetailFallback(false);
    }

    private void startDetailFallbackFromMenu() {
        // v3.1.33：严格原片源模式下区分「已锁定」与普通「无可用源」提示
        if (strictOriginalSource) {
            Toast.makeText(this, "已锁定原片源，不支持换源", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!startDetailFallback(true)) {
            Toast.makeText(this, "暂无可切换的片源", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean startDetailFallback(boolean manual) {
        // v3.1.33：严格原片源模式禁止跨源 fallback 会话（含自动耗尽与手动换源）
        if (strictOriginalSource) return false;
        SourceBean currentSource = ApiConfig.get().getSource(sourceKey);
        if (isFinishing() || currentSource == null || !currentSource.isChangeable()) {
            return false;
        }
        if (detailFallbackActive) {
            return true;
        }
        detailFallbackKeepCurrentDetail = mVideo != null && vodInfo != null
                && vodInfo.seriesMap != null && !vodInfo.seriesMap.isEmpty();
        llLayout.removeCallbacks(detailFallbackDetailTimeout);
        captureDetailFallbackEpisode();
        if (mVideo != null && !TextUtils.isEmpty(mVideo.name)) {
            vod_name = mVideo.name;
        }
        if (TextUtils.isEmpty(vod_name)) {
            return false;
        }
        detailFallbackExcludedSourceKey = sourceKey;
        detailFallbackTitle = vod_name.trim();
        addDetailFallbackUsedSource(sourceKey);
        if (loadDetailFallbackCache()) {
            return true;
        }
        LOG.i("echo-detail fallback " + (manual ? "manual" : "after lines exhausted") + ": " + vod_name);
        startDetailFallback();
        return detailFallbackActive;
    }

    private void startDetailFallback() {
        // v3.1.33：兜底守卫，确保严格原片源模式在任何路径下都不启动 fallback 会话
        if (strictOriginalSource) return;
        detailFallbackTitle = vod_name == null ? "" : vod_name.trim();
        if (TextUtils.isEmpty(detailFallbackTitle)) {
            showDetailEmpty();
            return;
        }

        for (SourceBean bean : ApiConfig.get().getSourceBeanList()) {
            if (SourceManager.isHidden(bean.getKey())) continue;
            if (bean.isSearchable() && bean.isChangeable() && !TextUtils.equals(bean.getKey(), detailFallbackExcludedSourceKey) && !isDetailFallbackSourceUsed(bean.getKey())) {
                detailFallbackSourceOrder.add(bean.getKey());
            }
        }
        if (detailFallbackSourceOrder.isEmpty()) {
            if (!detailFallbackKeepCurrentDetail) {
                showDetailEmpty();
            }
            return;
        }

        detailFallbackActive = true;
        detailFallbackSearching = true;
        detailFallbackSearchCollecting = true;
        detailFallbackSearchTimedOut = false;
        detailFallbackDetailTimedOut = false;
        detailFallbackSearchTimeoutScheduled = false;
        detailFallbackLoadingCandidate = false;
        detailFallbackBatchIndex = 0;
        detailFallbackNextSourceIndex = 0;
        detailFallbackToken = "detail_fallback_" + (++detailFallbackRequestIndex);
        detailFallbackTriedKeys.add(getDetailFallbackKey(sourceKey, vodId));
        LOG.i("echo-detail fallback search: " + detailFallbackTitle + ", sources=" + detailFallbackSourceOrder.size());
        scheduleDetailFallbackSearch();
    }

    private void captureDetailFallbackEpisode() {
        detailFallbackEpisode = null;
        detailFallbackEpisodeIndex = -1;
        if (vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag)) {
            return;
        }
        List<VodInfo.VodSeries> seriesList = vodInfo.seriesMap.get(vodInfo.playFlag);
        if (seriesList == null || seriesList.isEmpty()) {
            return;
        }
        detailFallbackEpisodeIndex = Math.max(0, Math.min(vodInfo.playIndex, seriesList.size() - 1));
        detailFallbackEpisode = seriesList.get(detailFallbackEpisodeIndex);
    }

    private void restoreDetailFallbackEpisode() {
        if (detailFallbackEpisode == null || detailFallbackEpisodeIndex < 0 || vodInfo == null || vodInfo.seriesMap == null) {
            return;
        }
        String preferredFlag = vodInfo.playFlag;
        List<VodInfo.VodSeries> preferredList = vodInfo.seriesMap.get(preferredFlag);
        int matchedIndex = findMatchingEpisodeIndex(detailFallbackEpisode, preferredList);
        if (matchedIndex >= 0) {
            vodInfo.playIndex = matchedIndex;
            return;
        }
        if (vodInfo.seriesFlags != null) {
            for (VodInfo.VodSeriesFlag seriesFlag : vodInfo.seriesFlags) {
                if (seriesFlag == null || TextUtils.isEmpty(seriesFlag.name) || TextUtils.equals(preferredFlag, seriesFlag.name)) {
                    continue;
                }
                List<VodInfo.VodSeries> seriesList = vodInfo.seriesMap.get(seriesFlag.name);
                matchedIndex = findMatchingEpisodeIndex(detailFallbackEpisode, seriesList);
                if (matchedIndex >= 0) {
                    vodInfo.playFlag = seriesFlag.name;
                    vodInfo.playIndex = matchedIndex;
                    return;
                }
            }
        }
        for (String flag : vodInfo.seriesMap.keySet()) {
            if (TextUtils.equals(preferredFlag, flag) || containsSeriesFlag(flag)) {
                continue;
            }
            List<VodInfo.VodSeries> seriesList = vodInfo.seriesMap.get(flag);
            matchedIndex = findMatchingEpisodeIndex(detailFallbackEpisode, seriesList);
            if (matchedIndex >= 0) {
                vodInfo.playFlag = flag;
                vodInfo.playIndex = matchedIndex;
                return;
            }
        }
        if (preferredList != null && !preferredList.isEmpty()) {
            vodInfo.playIndex = Math.max(0, Math.min(detailFallbackEpisodeIndex, preferredList.size() - 1));
        }
    }

    private boolean containsSeriesFlag(String name) {
        if (vodInfo == null || vodInfo.seriesFlags == null) {
            return false;
        }
        for (VodInfo.VodSeriesFlag flag : vodInfo.seriesFlags) {
            if (flag != null && TextUtils.equals(flag.name, name)) {
                return true;
            }
        }
        return false;
    }

    private void onDetailFallbackSearchResult(AbsXml data) {
        if (!detailFallbackActive || !detailFallbackSearchCollecting || data == null || !detailFallbackBatchToken.equals(data.searchToken)) {
            return;
        }
        // v3.1.18：每源可能有 2 个变体请求（原词、基名），全部返回后该源才算结束
        completeDetailFallbackPending(data.sourceKey);
        if (data.movie != null && data.movie.videoList != null) {
            boolean seasonTitle = SeasonTitle.queryHasSeason(detailFallbackTitle);
            for (Movie.Video video : data.movie.videoList) {
                if (video == null || TextUtils.isEmpty(video.id) || isDetailFallbackSourceUsed(video.sourceKey)) {
                    continue;
                }
                String videoName = video.name == null ? "" : video.name.trim();
                // 带季：严格季号一致（原逻辑是「与片名完全相同」）；无季：保持原名严格相等
                boolean nameHit = seasonTitle
                        ? SeasonTitle.matches(detailFallbackTitle, videoName)
                        : detailFallbackTitle.equals(videoName);
                if (!nameHit || !detailFallbackCandidateCompatible(video)) {
                    continue;
                }
                String candidateKey = getDetailFallbackKey(video.sourceKey, video.id);
                if (!detailFallbackTriedKeys.contains(candidateKey) && detailFallbackCandidateKeys.add(candidateKey)) {
                    detailFallbackCandidates.add(video);
                    cacheDetailFallbackCandidate(video);
                }
            }
        }
        if (!detailFallbackLoadingCandidate && !detailFallbackCandidates.isEmpty()
                && (!detailFallbackSearchTimedOut || detailFallbackDetailTimedOut)) {
            LOG.i("echo-detail fallback candidates: " + detailFallbackCandidates.size());
            loadNextDetailFallbackSource();
        }
        if (!detailFallbackLoadingCandidate) {
            continueDetailFallbackAfterPending();
        }
    }

    /**
     * v3.1.18-FIX：pending 变化后的统一收尾——仍在搜索且无在途源则调度下一批；
     * 已不再派发且无在途源则结束收集。超时后（searchTimedOut）不急着结束收集，
     * 保持「超时后仍可复用迟到结果」的既有语义。
     */
    private void continueDetailFallbackAfterPending() {
        if (detailFallbackLoadingCandidate) {
            return;
        }
        if (detailFallbackSearching) {
            scheduleDetailFallbackSearch();
        } else if (detailFallbackPendingSources.isEmpty() && !detailFallbackSearchTimedOut) {
            finishDetailFallbackSearchCollection();
        }
    }

    private void scheduleDetailFallbackSearch() {
        if (!detailFallbackActive || !detailFallbackSearching) {
            return;
        }
        if (!detailFallbackPendingSources.isEmpty() || detailFallbackLoadingCandidate) {
            return;
        }
        if (detailFallbackNextSourceIndex >= detailFallbackSourceOrder.size()) {
            detailFallbackSearching = false;
            llLayout.removeCallbacks(detailFallbackTimeout);
            stopDetailFallbackSearchExecutor();
            LOG.i("echo-detail fallback candidates: " + detailFallbackCandidates.size());
            loadNextDetailFallbackSource();
            return;
        }

        stopDetailFallbackSearchExecutor();
        detailFallbackSearchExecutor = Executors.newFixedThreadPool(DETAIL_FALLBACK_MAX_SEARCH);
        detailFallbackBatchToken = detailFallbackToken + "_batch_" + (++detailFallbackBatchIndex);
        int batchEnd = Math.min(detailFallbackNextSourceIndex + DETAIL_FALLBACK_MAX_SEARCH, detailFallbackSourceOrder.size());
        int batchMaxVariants = 1;
        while (detailFallbackNextSourceIndex < batchEnd) {
            final String searchKey = detailFallbackSourceOrder.get(detailFallbackNextSourceIndex++);
            final String searchTitle = detailFallbackTitle;
            final String searchToken = detailFallbackBatchToken;
            // v3.1.18：带季片名每源发 2 个变体（原词、基名），无季片名仍只发 1 个
            final List<String> searchWords = SeasonTitle.queryHasSeason(searchTitle)
                    ? SeasonTitle.variants(searchTitle, 2)
                    : Collections.singletonList(searchTitle);
            final int variantCount = Math.max(1, searchWords.size());
            if (variantCount > batchMaxVariants) batchMaxVariants = variantCount;
            detailFallbackPendingSources.put(searchKey, Integer.valueOf(variantCount));
            try {
                detailFallbackSearchExecutor.execute(new Runnable() {
                    @Override
                    public void run() {
                        int issued = 0;
                        try {
                            for (String wd : searchWords) {
                                sourceViewModel.getDetailFallbackSearch(searchKey, wd, searchToken);
                                issued++;
                            }
                        } catch (Throwable th) {
                            // v3.1.18-FIX：该源有变体请求未发出（异常/源不存在），补齐 pending 计数，
                            // 避免计数停在 1 只能等批次超时
                        }
                        int missing = variantCount - issued;
                        if (missing > 0) releaseDetailFallbackPending(searchKey, missing);
                    }
                });
            } catch (Throwable th) {
                // 线程池拒绝/创建线程失败：整源请求都未发出，直接补齐计数
                releaseDetailFallbackPending(searchKey, variantCount);
            }
        }
        if (!detailFallbackSearchTimeoutScheduled) {
            detailFallbackSearchTimeoutScheduled = true;
            // 带季双变体批次按变体数放大超时（上限 DETAIL_FALLBACK_MAX_VARIANTS），无季批次不变
            int factor = Math.max(1, Math.min(DETAIL_FALLBACK_MAX_VARIANTS, batchMaxVariants));
            llLayout.postDelayed(detailFallbackTimeout,
                    DETAIL_FALLBACK_SEARCH_TIMEOUT_MS * factor);
        }
    }

    /**
     * v3.1.18-FIX：某源有 count 个变体请求未发出时，在主线程补齐 pending 计数并推进调度
     * （runOnUiThread 在 UI 线程会直接执行，工作线程会 post 到主线程，不会跨线程改 map）。
     */
    private void releaseDetailFallbackPending(final String sourceKey, final int count) {
        if (sourceKey == null || count <= 0) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!detailFallbackActive) return;
                for (int i = 0; i < count; i++) {
                    completeDetailFallbackPending(sourceKey);
                }
                continueDetailFallbackAfterPending();
            }
        });
    }

    /** v3.1.18：某源的一个在途变体请求返回或未发出，计数减到 0 才移除（视为该源整体结束）。 */
    private void completeDetailFallbackPending(String sourceKey) {
        if (sourceKey == null) return;
        Integer remain = detailFallbackPendingSources.get(sourceKey);
        if (remain == null) return;
        if (remain.intValue() <= 1) {
            detailFallbackPendingSources.remove(sourceKey);
        } else {
            detailFallbackPendingSources.put(sourceKey, Integer.valueOf(remain.intValue() - 1));
        }
    }

    private void finishDetailFallbackSearchOnTimeout() {
        if (!detailFallbackActive || !detailFallbackSearching) {
            return;
        }
        detailFallbackSearchTimeoutScheduled = false;
        LOG.i("echo-detail fallback search timeout: " + detailFallbackBatchToken);
        // Keep the current 20 searches alive so late results can be used by the next fallback source.
        detailFallbackSearching = false;
        detailFallbackSearchTimedOut = true;
        detailFallbackNextSourceIndex = detailFallbackSourceOrder.size();
        // v3.1.18-FIX：超时后清理 pending 计数（迟到的结果只会被忽略计数），避免 map 残留
        detailFallbackPendingSources.clear();
        if (!detailFallbackLoadingCandidate) {
            LOG.i("echo-detail fallback candidates: " + detailFallbackCandidates.size());
            if (!detailFallbackCandidates.isEmpty()) {
                loadNextDetailFallbackSource();
            } else {
                showDetailFallbackEmptyIfNeeded();
            }
        }
    }

    private void loadNextDetailFallbackSource() {
        while (!detailFallbackCandidates.isEmpty()) {
            Movie.Video video = detailFallbackCandidates.remove(0);
            String candidateKey = getDetailFallbackKey(video.sourceKey, video.id);
            if (isDetailFallbackSourceUsed(video.sourceKey) || !detailFallbackTriedKeys.add(candidateKey)) {
                continue;
            }
            LOG.i("echo-detail fallback source: " + video.sourceKey + ", id=" + video.id);
            detailFallbackLoadingCandidate = true;
            detailFallbackDetailTimedOut = false;
            addDetailFallbackUsedSource(video.sourceKey);
            vod_name = video.name == null ? "" : video.name;
            vod_picture = video.pic == null ? "" : video.pic;
            loadDetail(video.id, video.sourceKey, true);
            return;
        }
        if (detailFallbackSearching || detailFallbackSearchCollecting) {
            if (detailFallbackPendingSources.isEmpty()) {
                if (detailFallbackSearching) {
                    scheduleDetailFallbackSearch();
                } else {
                    finishDetailFallbackSearchCollection();
                }
            }
            return;
        }
        finishDetailFallbackWithoutResult();
    }

    private void finishDetailFallbackSearchCollection() {
        if (!detailFallbackSearchCollecting) {
            return;
        }
        detailFallbackSearchCollecting = false;
        stopDetailFallbackSearchExecutor();
        OkGo.getInstance().cancelTag(DETAIL_FALLBACK_SEARCH_TAG);
        if (!detailFallbackLoadingCandidate) {
            finishDetailFallbackWithoutResult();
        }
    }

    private void showDetailFallbackEmptyIfNeeded() {
        if (!detailFallbackKeepCurrentDetail) {
            showDetailEmpty();
        }
    }

    private void finishDetailFallbackWithoutResult() {
        boolean keepCurrentDetail = detailFallbackKeepCurrentDetail;
        resetDetailFallback();
        if (!keepCurrentDetail) {
            showDetailEmpty();
        }
    }

    private void finishDetailFallbackDetailOnTimeout() {
        if (!detailFallbackActive || !detailFallbackLoadingCandidate) {
            return;
        }
        LOG.i("echo-detail fallback detail timeout: " + sourceKey);
        detailFallbackLoadingCandidate = false;
        detailFallbackDetailTimedOut = true;
        OkGo.getInstance().cancelTag("detail");
        loadNextDetailFallbackSource();
    }

    private String getDetailFallbackKey(String key, String id) {
        return (key == null ? "" : key) + "|" + (id == null ? "" : id);
    }

    /**
     * v3.1.25：换源候选池 key 纳入 canon 锚点，避免同名作品共享候选池与已用源集合。
     * 所有访问点实时基于当前 {@link #detailFallbackTitle} / canon 状态计算，不使用缓存字段，
     * 避免 canon 重置或 {@code startDetailFallback(true)} 改写片名后出现两个分裂的 key。
     */
    private String detailFallbackPoolKey(String title) {
        String t = title == null ? "" : title.trim();
        return t + "|" + canonTmdbId + "|" + canonAnchorYear + "|" + canonSeason + "|" + canonMediaType;
    }

    /** v3.1.25：候选年份/媒体类型硬门槛（仅双方信息明确时生效，避免同名重拍串入）；带季豁免年份门槛。 */
    private boolean detailFallbackCandidateCompatible(Movie.Video video) {
        if (video == null) return false;
        int anchorYear = canonAnchorYear > 0 ? canonAnchorYear : canonYear;
        // v3.1.25 修订：带季条目季播出年与源站节目首播年常差多年，仅无季场景应用年份差≤1 门槛
        if (canonSeason <= 0 && anchorYear > 0 && video.year > 0
                && Math.abs(video.year - anchorYear) > 1) return false;
        if (!TextUtils.isEmpty(canonMediaType)) {
            String ch = PinText.channelFromType(video.type);
            String candMedia = PinConfig.CH_MOVIE.equals(ch) ? "movie"
                    : ((PinConfig.CH_SERIES.equals(ch) || PinConfig.CH_VARIETY.equals(ch)
                        || PinConfig.CH_ANIME.equals(ch)) ? "tv" : "");
            if (!candMedia.isEmpty() && !canonMediaType.equals(candMedia)) return false;
        }
        return true;
    }

    /**
     * v3.1.25 修订：换源后新 detail 若与 canon 锚点明显冲突，彻底重置全部 canon 锚点，
     * 禁止把 A 的 tmdbId 贴到 B（否则跨源续播键会把两部作品的进度串在一起）。
     * <p>冲突口径：片名冲突且年份差&gt;1；或年份差≥4 且片名有重合但明显非同部；
     * 带季条目额外检查显式季号冲突（季年与节目首播年差多年不作为冲突依据）。</p>
     */
    private void reconcileCanonAnchor(Movie.Video video) {
        if (video == null) return;
        String an = PinText.norm(canonAnchorTitle);
        String cn = PinText.norm(video.name);
        if (an.isEmpty() || cn.isEmpty()) return;
        int anchorYear = canonAnchorYear > 0 ? canonAnchorYear : canonYear;
        int y = video.year;
        boolean yearKnown = anchorYear > 0 && y > 0;
        int diff = yearKnown ? Math.abs(y - anchorYear) : 0;
        boolean titleRelated = an.equals(cn) || an.contains(cn) || cn.contains(an);
        boolean nameConflict = !titleRelated;
        double overlap = titleOverlap(an, cn);
        boolean conflict;
        if (canonSeason > 0) {
            SeasonTitle.Parsed p = SeasonTitle.parseCandidate(video.name, false);
            boolean seasonMismatch = p.hasSeason && p.season > 0 && p.season != canonSeason;
            conflict = seasonMismatch || (nameConflict && overlap < 0.3d);
        } else if (canonTmdbId > 0 && anchorYear <= 0 && y > 0) {
            // v3.1.26 S6：锚点年份未知不再单独判冲突（避免源站错标年份误清 canon 中断续播），
            // 仅片名相关且 canonYear 与 y 差 >1 时才判冲突
            conflict = titleRelated && canonYear > 0 && Math.abs(y - canonYear) > 1;
        } else {
            conflict = (nameConflict && yearKnown && diff > 1)
                    || (diff >= 4 && !an.equals(cn) && overlap > 0d && overlap < 0.85d);
        }
        if (conflict) {
            LOG.i("echo-detail canon anchor conflict: reset canonTmdbId=" + canonTmdbId
                    + ", anchor=" + canonAnchorTitle + "/" + anchorYear
                    + ", detail=" + video.name + "/" + y);
            try {
                PinBindingStore.invalidate(
                        PinBindingStore.identityKey(canonMediaType, canonTmdbId, canonAnchorTitle, anchorYear),
                        sourceKey);
            } catch (Throwable ignored) {
            }
            canonTmdbId = 0L;
            canonYear = 0;
            canonSeason = 0;
            canonMediaType = "";
            canonAnchorYear = 0;
        }
    }

    /** 去重字符重合率：共有字符数 / 两者较长长度。 */
    private static double titleOverlap(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0d;
        HashSet<Character> chars = new HashSet<Character>();
        for (int i = 0; i < a.length(); i++) chars.add(Character.valueOf(a.charAt(i)));
        int common = 0;
        for (int i = 0; i < b.length(); i++) {
            if (chars.remove(Character.valueOf(b.charAt(i)))) common++;
        }
        int max = Math.max(a.length(), b.length());
        return max <= 0 ? 0d : (double) common / max;
    }

    private boolean loadDetailFallbackCache() {
        List<Movie.Video> cachedCandidates = detailFallbackCache.get(detailFallbackPoolKey(detailFallbackTitle));
        if (cachedCandidates == null || cachedCandidates.isEmpty()) {
            return false;
        }
        for (Movie.Video video : cachedCandidates) {
            SourceBean source = video == null ? null : ApiConfig.get().getSource(video.sourceKey);
            if (video == null || source == null || !source.isChangeable()
                    || TextUtils.equals(video.sourceKey, detailFallbackExcludedSourceKey) || isDetailFallbackSourceUsed(video.sourceKey)) {
                continue;
            }
            String candidateKey = getDetailFallbackKey(video.sourceKey, video.id);
            if (detailFallbackCandidateKeys.add(candidateKey)) {
                detailFallbackCandidates.add(video);
            }
        }
        if (detailFallbackCandidates.isEmpty()) {
            return false;
        }
        detailFallbackActive = true;
        detailFallbackLoadingCandidate = false;
        detailFallbackTriedKeys.add(getDetailFallbackKey(sourceKey, vodId));
        LOG.i("echo-detail fallback cache: " + detailFallbackPoolKey(detailFallbackTitle)
                + ", candidates=" + detailFallbackCandidates.size());
        loadNextDetailFallbackSource();
        return true;
    }

    private void cacheDetailFallbackCandidates(String title, List<Movie.Video> candidates) {
        title = title == null ? "" : title.trim();
        if (TextUtils.isEmpty(title) || candidates == null || candidates.isEmpty()) {
            return;
        }
        String poolKey = detailFallbackPoolKey(title);
        List<Movie.Video> cachedCandidates = detailFallbackCache.get(poolKey);
        if (cachedCandidates == null) {
            cachedCandidates = new ArrayList<>();
            detailFallbackCache.put(poolKey, cachedCandidates);
        }
        for (Movie.Video video : candidates) {
            if (cachedCandidates.size() >= DETAIL_FALLBACK_MAX_SEARCH || video == null
                    || TextUtils.isEmpty(video.id)) {
                continue;
            }
            // v3.1.18：带季片名按季号匹配，无季仍按原名严格相等
            String videoName = video.name == null ? "" : video.name.trim();
            boolean nameHit = SeasonTitle.queryHasSeason(title)
                    ? SeasonTitle.matches(title, videoName)
                    : TextUtils.equals(title, videoName);
            if (!nameHit || !detailFallbackCandidateCompatible(video)) {
                continue;
            }
            String candidateKey = getDetailFallbackKey(video.sourceKey, video.id);
            boolean exists = false;
            for (Movie.Video cachedVideo : cachedCandidates) {
                if (candidateKey.equals(getDetailFallbackKey(cachedVideo.sourceKey, cachedVideo.id))) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                cachedCandidates.add(video);
            }
        }
    }

    private void cacheDetailFallbackCandidate(Movie.Video video) {
        String poolKey = detailFallbackPoolKey(detailFallbackTitle);
        List<Movie.Video> cachedCandidates = detailFallbackCache.get(poolKey);
        if (cachedCandidates == null) {
            cachedCandidates = new ArrayList<>();
            detailFallbackCache.put(poolKey, cachedCandidates);
        }
        String candidateKey = getDetailFallbackKey(video.sourceKey, video.id);
        for (Movie.Video cachedVideo : cachedCandidates) {
            if (candidateKey.equals(getDetailFallbackKey(cachedVideo.sourceKey, cachedVideo.id))) {
                return;
            }
        }
        cachedCandidates.add(video);
    }

    private void addDetailFallbackUsedSource(String sourceKey) {
        if (TextUtils.isEmpty(detailFallbackTitle) || TextUtils.isEmpty(sourceKey)) {
            return;
        }
        String poolKey = detailFallbackPoolKey(detailFallbackTitle);
        Set<String> usedSources = detailFallbackUsedSourceKeys.get(poolKey);
        if (usedSources == null) {
            usedSources = new HashSet<>();
            detailFallbackUsedSourceKeys.put(poolKey, usedSources);
        }
        usedSources.add(sourceKey);
    }

    private boolean isDetailFallbackSourceUsed(String sourceKey) {
        Set<String> usedSources = detailFallbackUsedSourceKeys.get(detailFallbackPoolKey(detailFallbackTitle));
        return usedSources != null && usedSources.contains(sourceKey);
    }

    private void showDetailEmpty() {
        showEmpty();
        llPlayerFragmentContainer.setVisibility(View.GONE);
        llPlayerFragmentContainerBlock.setVisibility(View.GONE);
    }

    private void resetDetailFallback() {
        detailFallbackActive = false;
        detailFallbackSearching = false;
        detailFallbackSearchCollecting = false;
        detailFallbackSearchTimedOut = false;
        detailFallbackDetailTimedOut = false;
        detailFallbackSearchTimeoutScheduled = false;
        detailFallbackKeepCurrentDetail = false;
        detailFallbackLoadingCandidate = false;
        detailFallbackBatchIndex = 0;
        detailFallbackNextSourceIndex = 0;
        detailFallbackToken = "";
        detailFallbackBatchToken = "";
        detailFallbackTitle = "";
        detailFallbackExcludedSourceKey = "";
        detailFallbackSourceOrder.clear();
        detailFallbackCandidates.clear();
        detailFallbackPendingSources.clear();
        detailFallbackCandidateKeys.clear();
        detailFallbackTriedKeys.clear();
        detailFallbackEpisode = null;
        detailFallbackEpisodeIndex = -1;
        if (llLayout != null) {
            llLayout.removeCallbacks(detailFallbackTimeout);
            llLayout.removeCallbacks(detailFallbackDetailTimeout);
        }
        stopDetailFallbackSearchExecutor();
        OkGo.getInstance().cancelTag(DETAIL_FALLBACK_SEARCH_TAG);
    }

    private void stopDetailFallbackSearchExecutor() {
        if (detailFallbackSearchExecutor != null) {
            detailFallbackSearchExecutor.shutdownNow();
            detailFallbackSearchExecutor = null;
        }
    }

    private boolean isFirstLoad = true;
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void refresh(RefreshEvent event) {
        if (event.type == RefreshEvent.TYPE_REFRESH) {
            if (event.obj != null) {
                if (event.obj instanceof VodInfo) {
                    syncPlayingVodInfo((VodInfo) event.obj);
                } else if (event.obj instanceof Integer) {
                    int index = (int) event.obj;
                    for (int j = 0; j < Objects.requireNonNull(vodInfo.seriesMap.get(vodInfo.playFlag)).size(); j++) {
                        seriesAdapter.getData().get(j).selected = false;
                        seriesAdapter.notifyItemChanged(j);
                    }
                    seriesAdapter.getData().get(index).selected = true;
                    seriesAdapter.notifyItemChanged(index);
                    if(!isFirstLoad)mGridView.setSelection(index);
                    vodInfo.playIndex = index;
                    routeSwitchSeries = seriesAdapter.getData().get(index);
                    //保存历史
                    insertVod(firstsourceKey, vodInfo);
                    isFirstLoad = false;
                } else if (event.obj instanceof JSONObject) {
                    vodInfo.playerCfg = event.obj.toString();
                    //保存历史
                    insertVod(firstsourceKey, vodInfo);
                } else if (event.obj instanceof String) {
                    String url = event.obj.toString();
                    //设置更新播放地址
                    setTvPlayUrl(url);
                }

            }
        } else if (event.type == RefreshEvent.TYPE_PLAY_QUALITY) {
            updateQualityOptions(event.obj instanceof JSONObject ? (JSONObject) event.obj : null);
        } else if (event.type == RefreshEvent.TYPE_QUICK_SEARCH_SELECT) {
            // v3.1.33：历史直达严格锁定原片源，禁止快搜选片改源（非 strict 入口行为不变）
            if (strictOriginalSource) return;
            if (event.obj != null) {
                Movie.Video video = (Movie.Video) event.obj;
                vod_name = video.name;
                vod_picture = video.pic;
                loadDetail(video.id, video.sourceKey);
            }
        } else if (event.type == RefreshEvent.TYPE_QUICK_SEARCH_WORD_CHANGE) {
            if (event.obj != null) {
                String word = (String) event.obj;
                switchSearchWord(word);
            }
        } else if (event.type == RefreshEvent.TYPE_QUICK_SEARCH_RESULT) {
            try {
                searchData(event.obj == null ? null : (AbsXml) event.obj);
            } catch (Exception e) {
                searchData(null);
            }
        }
    }

    private String searchTitle = "";
    private boolean hadQuickStart = false;
    private String quickSearchVodKey = "";
    private final List<Movie.Video> quickSearchData = new ArrayList<>();
    /** v3.1.18：快搜去重键（sourceKey|id），避免双变体请求把同一条重复加入。 */
    private final Set<String> quickSearchSeenKeys = new HashSet<>();
    private final List<String> quickSearchWord = new ArrayList<>();
    private ExecutorService searchExecutorService = null;
    private ExecutorService detailFallbackSearchExecutor;
    private final List<String> detailFallbackSourceOrder = new ArrayList<>();
    private final List<Movie.Video> detailFallbackCandidates = new ArrayList<>();
    private final HashMap<String, List<Movie.Video>> detailFallbackCache = new HashMap<>();
    private final HashMap<String, Set<String>> detailFallbackUsedSourceKeys = new HashMap<>();
    /**
     * v3.1.18：由 Set 改为「源 → 在途请求数」；带季片名会对每源发 2 个变体请求（原词、基名），
     * 全部回调到达（计数减到 0）才移除该源并调度下一批。
     */
    private final HashMap<String, Integer> detailFallbackPendingSources = new HashMap<>();
    private final Set<String> detailFallbackCandidateKeys = new HashSet<>();
    private final Set<String> detailFallbackTriedKeys = new HashSet<>();
    private VodInfo.VodSeries detailFallbackEpisode;
    private int detailFallbackEpisodeIndex = -1;
    private boolean detailFallbackActive;
    private boolean detailFallbackSearching;
    private boolean detailFallbackSearchCollecting;
    private boolean detailFallbackSearchTimedOut;
    private boolean detailFallbackDetailTimedOut;
    private boolean detailFallbackSearchTimeoutScheduled;
    private boolean detailFallbackKeepCurrentDetail;
    private boolean detailFallbackLoadingCandidate;
    private int detailFallbackRequestIndex;
    private int detailFallbackBatchIndex;
    private int detailFallbackNextSourceIndex;
    private String detailFallbackToken = "";
    private String detailFallbackBatchToken = "";
    private String detailFallbackTitle = "";
    private String detailFallbackExcludedSourceKey = "";
    private final Runnable detailFallbackTimeout = new Runnable() {
        @Override
        public void run() {
            finishDetailFallbackSearchOnTimeout();
        }
    };
    private final Runnable detailFallbackDetailTimeout = new Runnable() {
        @Override
        public void run() {
            finishDetailFallbackDetailOnTimeout();
        }
    };

    private void switchSearchWord(String word) {
        OkGo.getInstance().cancelTag("quick_search");
        quickSearchData.clear();
        quickSearchSeenKeys.clear();
        searchTitle = word;
        searchResult();
    }

    private void startQuickSearch() {
        initCheckedSourcesForSearch();
        String currentVodKey = sourceKey + ":" + vodId;
        if (hadQuickStart && TextUtils.equals(quickSearchVodKey, currentVodKey))
            return;
        hadQuickStart = true;
        quickSearchVodKey = currentVodKey;
        pauseRunnable = null;
        OkGo.getInstance().cancelTag("quick_search");
        quickSearchWord.clear();
        searchTitle = mVideo.name;
        quickSearchData.clear();
        quickSearchSeenKeys.clear();
        // v3.1.18：splitWords 已含「基名」变体（如 现在就出发第四季 → 现在就出发）。
        // 词条标签展示基名，点击基名标签走「无季」规则看各季（交付总监裁决③）。
        quickSearchWord.addAll(SearchHelper.splitWords(searchTitle));

        searchResult();
    }

    private void searchResult() {
        try {
            if (searchExecutorService != null) {
                searchExecutorService.shutdownNow();
                searchExecutorService = null;
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        searchExecutorService = Executors.newFixedThreadPool(5);
        List<SourceBean> searchRequestList = new ArrayList<>();
        searchRequestList.addAll(ApiConfig.get().getSourceBeanList());
        SourceBean home = ApiConfig.get().getHomeSourceBean();
        searchRequestList.remove(home);
        searchRequestList.add(0, home);

        ArrayList<String> siteKey = new ArrayList<>();
        for (SourceBean bean : searchRequestList) {
            if (!bean.isSearchable() || !bean.isQuickSearch()) {
                continue;
            }
            if (SourceManager.isHidden(bean.getKey())) {
                continue;
            }
            if (mCheckSources != null && !mCheckSources.containsKey(bean.getKey())) {
                continue;
            }
            siteKey.add(bean.getKey());
        }
        final String currentTitle = searchTitle;
        // v3.1.18：带季片名对每个源发 2 个变体请求（原词、基名），无季片名仍只发 1 个
        final List<String> searchWords = SeasonTitle.queryHasSeason(currentTitle)
                ? SeasonTitle.variants(currentTitle, 2)
                : Collections.singletonList(currentTitle);
        for (String key : siteKey) {
            searchExecutorService.execute(new Runnable() {
                @Override
                public void run() {
                    for (String wd : searchWords) {
                        sourceViewModel.getQuickSearch(key, wd);
                    }
                }
            });
        }
    }

    /** v3.1.18-FIX：快搜去重键统一构造，空值安全（避免 null 拼串或 NPE）。 */
    private static String quickSearchKey(String sourceKey, String id) {
        return (sourceKey == null ? "" : sourceKey) + "|" + (id == null ? "" : id);
    }

    private void searchData(AbsXml absXml) {
        if (absXml != null && absXml.movie != null && absXml.movie.videoList != null && absXml.movie.videoList.size() > 0) {
            List<Movie.Video> data = new ArrayList<>();
            for (Movie.Video video : absXml.movie.videoList) {
                if (video == null)
                    continue;
                // 去除当前相同的影片（空值安全，避免 NPE）
                if (TextUtils.equals(video.sourceKey, sourceKey) && TextUtils.equals(video.id, vodId))
                    continue;
                // 快搜同样使用关键词匹配（片名包含关键词；带季时严格季号一致，见 FilterEngine）
                if (!FilterEngine.strictTitleMatch(searchTitle, video.name))
                    continue;
                // v3.1.18：双变体（原词/基名）可能返回同一条，按 sourceKey+id 去重后再入列表；
                // 空 id 无法唯一标识同一条，不参与去重（保留原逻辑，避免把不同条目折叠成一条）
                String quickKey = quickSearchKey(video.sourceKey, video.id);
                if (!TextUtils.isEmpty(video.id) && !quickSearchSeenKeys.add(quickKey))
                    continue;
                data.add(video);
            }
            quickSearchData.addAll(data);
            EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_QUICK_SEARCH, data));
        }
    }

    private void syncPlayingVodInfo(VodInfo playingVodInfo) {
        if (playingVodInfo == null || vodInfo == null || vodInfo.seriesMap == null) {
            return;
        }
        String newFlag = playingVodInfo.playFlag;
        if (TextUtils.isEmpty(newFlag) || !vodInfo.seriesMap.containsKey(newFlag)) {
            return;
        }
        List<VodInfo.VodSeries> newSeriesList = vodInfo.seriesMap.get(newFlag);
        if (newSeriesList == null || newSeriesList.isEmpty()) {
            return;
        }

        String oldFlag = vodInfo.playFlag;
        int oldIndex = vodInfo.playIndex;
        boolean sameFlag = TextUtils.equals(oldFlag, newFlag);
        VodInfo.VodSeries playingSeries = getPlayingSeries(playingVodInfo, newFlag);
        int newIndex = findMatchingEpisodeIndex(playingSeries, newSeriesList);
        vodInfo.playFlag = newFlag;
        vodInfo.playIndex = newIndex;
        if (playingVodInfo.playerCfg != null) {
            vodInfo.playerCfg = playingVodInfo.playerCfg;
        }

        for (VodInfo.VodSeriesFlag flag : vodInfo.seriesFlags) {
            flag.selected = flag.name.equals(newFlag);
        }
        for (List<VodInfo.VodSeries> seriesList : vodInfo.seriesMap.values()) {
            if (seriesList == null) {
                continue;
            }
            for (VodInfo.VodSeries series : seriesList) {
                series.selected = false;
            }
        }
        if (newIndex >= 0) {
            newSeriesList.get(newIndex).selected = true;
            routeSwitchSeries = newSeriesList.get(newIndex);
        }

        seriesFlagAdapter.notifyDataSetChanged();
        if (sameFlag && newIndex >= 0 && oldIndex >= 0 && oldIndex < newSeriesList.size()) {
            if (oldIndex != newIndex) {
                seriesAdapter.notifyItemChanged(oldIndex);
                seriesAdapter.notifyItemChanged(newIndex);
            }
        } else {
            refreshList();
        }
        if (newIndex >= 0) {
            setTvPlayUrl(newSeriesList.get(newIndex).url);
        }

        int flagIndex = -1;
        for (int i = 0; i < vodInfo.seriesFlags.size(); i++) {
            if (vodInfo.seriesFlags.get(i).name.equals(newFlag)) {
                flagIndex = i;
                break;
            }
        }
        if (flagIndex >= 0) {
            mGridViewFlag.scrollToPosition(flagIndex);
            if (mGridViewFlag.hasFocus()) {
                mGridViewFlag.setSelection(flagIndex);
            }
        }
        if (!isFirstLoad && newIndex >= 0) {
            mGridView.setSelection(newIndex);
        }

        insertVod(firstsourceKey, vodInfo);
        isFirstLoad = false;
    }

    private VodInfo.VodSeries getPlayingSeries(VodInfo playingVodInfo, String flag) {
        if (playingVodInfo == null || playingVodInfo.seriesMap == null || TextUtils.isEmpty(flag)) {
            return null;
        }
        List<VodInfo.VodSeries> playingList = playingVodInfo.seriesMap.get(flag);
        if (playingList == null || playingList.isEmpty()) {
            return null;
        }
        int safeIndex = Math.max(0, Math.min(playingVodInfo.playIndex, playingList.size() - 1));
        return playingList.get(safeIndex);
    }

    private boolean isCurrentPreviewPlaying(int position) {
        if (!showPreview || previewVodInfo == null || vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag)) {
            return false;
        }
        if (!TextUtils.equals(vodInfo.playFlag, previewVodInfo.playFlag) || previewVodInfo.playIndex != position) {
            return false;
        }
        List<VodInfo.VodSeries> currentList = vodInfo.seriesMap.get(vodInfo.playFlag);
        if (currentList == null || position < 0 || position >= currentList.size()) {
            return false;
        }
        VodInfo.VodSeries currentSeries = currentList.get(position);
        VodInfo.VodSeries previewSeries = getPlayingSeries(previewVodInfo, previewVodInfo.playFlag);
        return currentSeries != null && previewSeries != null && TextUtils.equals(currentSeries.url, previewSeries.url);
    }

    private int findSameEpisodeIndex(VodInfo.VodSeries currentSeries, List<VodInfo.VodSeries> targetList, int fallbackIndex) {
        if (targetList == null || targetList.isEmpty()) {
            return 0;
        }
        int matchedIndex = findMatchingEpisodeIndex(currentSeries, targetList);
        return matchedIndex >= 0 ? matchedIndex : Math.max(0, Math.min(fallbackIndex, targetList.size() - 1));
    }

    private int findMatchingEpisodeIndex(VodInfo.VodSeries currentSeries, List<VodInfo.VodSeries> targetList) {
        if (targetList == null || targetList.isEmpty()) {
            return -1;
        }
        if (targetList.size() == 1) {
            return 0;
        }
        if (currentSeries == null || TextUtils.isEmpty(currentSeries.name)) {
            return -1;
        }
        int currentEpisode = extractEpisodeNumber(currentSeries.name);
        int matchedIndex = -1;
        int bestScore = 0;
        for (int i = 0; i < targetList.size(); i++) {
            VodInfo.VodSeries targetSeries = targetList.get(i);
            int score = getEpisodeMatchScore(currentSeries.name, currentEpisode, targetSeries == null ? null : targetSeries.name);
            if (score > bestScore) {
                bestScore = score;
                matchedIndex = i;
            }
        }
        return matchedIndex;
    }

    private int getEpisodeMatchScore(String currentName, int currentEpisode, String targetName) {
        if (TextUtils.isEmpty(currentName) || TextUtils.isEmpty(targetName)) {
            return 0;
        }
        if (targetName.equalsIgnoreCase(currentName)) {
            return 100;
        }
        if (currentEpisode >= 0 && extractEpisodeNumber(targetName) == currentEpisode) {
            return 80;
        }
        String currentLower = currentName.toLowerCase(Locale.ROOT);
        String targetLower = targetName.toLowerCase(Locale.ROOT);
        if (currentEpisode < 0 && currentName.length() >= 2 && targetLower.contains(currentLower)) {
            return 70;
        }
        if (currentEpisode < 0 && targetName.length() >= 2 && currentLower.contains(targetLower)) {
            return 60;
        }
        return 0;
    }

    private int extractEpisodeNumber(String name) {
        if (TextUtils.isEmpty(name)) {
            return -1;
        }
        try {
            String text = name.replaceAll("\\[.*?\\]|\\(.*?\\)", "");
            text = text.replaceAll("\\b(19|20)\\d{2}\\b", "");
            text = text.toLowerCase(Locale.ROOT).replaceAll("2160p|1080p|720p|480p|4k|h26[45]|x26[45]|mp4", "");
            Matcher matcher = Pattern.compile("(?i)(?:ep|\\u7b2c|e|[\\-\\.\\s])\\s?(\\d{1,4})").matcher(text);
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
            String number = text.replaceAll("\\D+", "");
            if (!TextUtils.isEmpty(number)) {
                return Integer.parseInt(number);
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private void insertVod(String sourceKey, VodInfo vodInfo) {
        try {
            vodInfo.playNote = vodInfo.seriesMap.get(vodInfo.playFlag).get(vodInfo.playIndex).name;
        } catch (Throwable th) {
            vodInfo.playNote = "";
        }
        RoomDataManger.insertVodRecord(sourceKey, vodInfo);
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_HISTORY_REFRESH));
    }

    @Override
    protected void onDestroy() {
        resetDetailFallback();
        super.onDestroy();
        try {
            if (searchExecutorService != null) {
                searchExecutorService.shutdownNow();
                searchExecutorService = null;
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        OkGo.getInstance().cancelTag("fenci");
        OkGo.getInstance().cancelTag("detail");
        OkGo.getInstance().cancelTag("quick_search");
        releasePlayFragment();
        EventBus.getDefault().unregister(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putBoolean(STATE_FULL_WINDOWS, fullWindows);
        // v3.1.19 M4：stayDetail 起播态需持久化，重建后仍按「未起播 = 静态占位」处理
        outState.putBoolean(STATE_PREVIEW_STARTED, previewStarted);
        // v3.1.33：自动起播入口保存用户当前线路/集数，旋转重建后 readIntentFlags 优先于 intent 旧值
        Intent entryIntent = getIntent();
        if (entryIntent != null && entryIntent.getBooleanExtra(EXTRA_AUTO_PLAY, false) && vodInfo != null) {
            outState.putString(STATE_AUTO_PLAY_FLAG, vodInfo.playFlag == null ? "" : vodInfo.playFlag);
            outState.putInt(STATE_AUTO_PLAY_INDEX, Math.max(vodInfo.playIndex, 0));
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onBackPressed() {
        if (fullWindows) {
            // v3.1.19 M4：stayDetail 不预建 PlayFragment，进程重建恢复 fullWindows 时 playFragment 可能为 null，
            // 原来直接 playFragment.onBackPressed() 会 NPE；这里判空兜底直接退出全屏
            boolean consumed = false;
            if (playFragment != null) {
                try {
                    consumed = playFragment.onBackPressed();
                } catch (Throwable th) {
                    th.printStackTrace();
                }
            }
            if (consumed) return;
            exitFullPreview();
            return;
        }
        if (mGridView != null && mGridView.hasFocus()
                && mGridViewFlag != null && mGridViewFlag.getVisibility() == View.VISIBLE) {
            try {
                if (seriesFlagFocus != null && seriesFlagFocus.isShown()
                        && seriesFlagFocus.requestFocus()) {
                    return;
                }
                if (mGridViewFlag.requestFocus()) {
                    return;
                }
            } catch (Throwable th) {
                th.printStackTrace();
            }
        }
        if(showPreview && playFragment!=null){
            try {
                playFragment.setPlayTitle(false);
                playFragment.setExitingPreview(true);
            } catch (Throwable th) {
                th.printStackTrace();
            }
        }
        super.onBackPressed();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && !fullWindows && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            startDetailFallbackFromMenu();
            return true;
        }
        if (event != null && playFragment != null && fullWindows) {
            if (playFragment.dispatchKeyEvent(event)) {
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event != null && playFragment != null && fullWindows) {
            if (playFragment.onKeyDown(keyCode,event)) {
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (event != null && playFragment != null && fullWindows) {
            if (playFragment.onKeyUp(keyCode,event)) {
                return true;
            }
        }
        return super.onKeyUp(keyCode, event);
    }

    // preview
    VodInfo previewVodInfo = null;
    boolean fullWindows = false;
    private int previewOrientation;
    private boolean previewOrientationChanged;
    ViewGroup.LayoutParams windowsPreview = null;
    ViewGroup.LayoutParams windowsFull = null;

    void toggleFullPreview() {
        setFullPreview(!fullWindows);
    }

    void enterFullPreview() {
        setFullPreview(true);
    }

    void exitFullPreview() {
        boolean needRefreshSeries = previewOrientationChanged;
        setFullPreview(false);
        previewOrientationChanged = false;
        if (needRefreshSeries) {
            refreshSeriesAfterFullPreview();
        } else {
            syncSeriesSelectionAfterFullPreview();
        }
    }

    private void refreshSeriesAfterFullPreview() {
        if (seriesAdapter == null || vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag)) return;
        if (vodInfo.seriesMap.get(vodInfo.playFlag) == null) return;
        mGridView.post(new Runnable() {
            @Override
            public void run() {
                mGridView.getRecycledViewPool().clear();
                mGridView.setAdapter(seriesAdapter);
                refreshList();
            }
        });
    }

    private void syncSeriesSelectionAfterFullPreview() {
        if (seriesAdapter == null || vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag)) return;
        List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(vodInfo.playFlag);
        if (list == null || list.isEmpty()) return;
        if (vodInfo.playIndex >= list.size()) {
            vodInfo.playIndex = list.size() - 1;
        }
        setSeriesGroupOptions();
        mGridView.post(new Runnable() {
            @Override
            public void run() {
                int firstVisible = mGridView.getFirstVisiblePosition();
                int lastVisible = mGridView.getLastVisiblePosition();
                if (vodInfo.playIndex >= 0 && (vodInfo.playIndex < firstVisible || vodInfo.playIndex > lastVisible)) {
                    customSeriesScrollPos(vodInfo.playIndex);
                }
            }
        });
        mSeriesGroupView.post(new Runnable() {
            @Override
            public void run() {
                if (mSeriesGroupView.getVisibility() == View.VISIBLE) {
                    mSeriesGroupView.scrollToPosition(selectedSeriesGroupPosition);
                }
            }
        });
    }

    void setFullPreview(boolean full) {
        if (windowsPreview == null) {
            windowsPreview = llPlayerFragmentContainer.getLayoutParams();
        }
        if (windowsFull == null) {
            windowsFull = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        if (full) {
            previewOrientation = getResources().getConfiguration().orientation;
            previewOrientationChanged = false;
        }
        fullWindows = full;
        if (playFragment != null) {
            playFragment.setAutoSwitchLineEnabled(!fullWindows);
            playFragment.setPreviewMode(!fullWindows);
        }
        llPlayerFragmentContainer.setVisibility(fullWindows || previewAreaVisible() ? View.VISIBLE : View.GONE);
        llPlayerFragmentContainer.setLayoutParams(fullWindows ? windowsFull : windowsPreview);
        setPreviewRoundClip(!fullWindows);
        llPlayerFragmentContainerBlock.setVisibility(!fullWindows && previewAreaVisible() ? View.VISIBLE : View.GONE);
        mGridView.setVisibility(fullWindows ? View.GONE : View.VISIBLE);
        mGridViewFlag.setVisibility(fullWindows ? View.GONE : View.VISIBLE);
        if (fullWindows) {
            tvSeriesGroup.setVisibility(View.GONE);
        } else {
            List<VodInfo.VodSeries> list = vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag) ? null : vodInfo.seriesMap.get(vodInfo.playFlag);
            tvSeriesGroup.setVisibility(list != null && list.size() > 1 ? View.VISIBLE : View.GONE);
            seriesFlagAdapter.notifyDataSetChanged();
            // v3.1.19：stayDetail 未起播时无小窗播放器，不需要 pauseForHidden
            if (!previewAreaVisible() && playFragment != null) playFragment.pauseForHidden();
            mGridView.requestFocus();
        }
        toggleSubtitleTextSize();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (fullWindows && newConfig.orientation != previewOrientation) {
            previewOrientation = newConfig.orientation;
            previewOrientationChanged = true;
        }
    }

    void ensurePlayFragment() {
        if (playFragment != null) return;
        playFragment = new PlayFragment();
        getSupportFragmentManager().beginTransaction().add(R.id.previewPlayer, playFragment).commitNowAllowingStateLoss();
        playFragment.setPreviewMode(!fullWindows);
    }

    void releasePlayFragment() {
        if (playFragment == null) return;
        getSupportFragmentManager().beginTransaction().remove(playFragment).commitNowAllowingStateLoss();
        playFragment = null;
    }

    void toggleSubtitleTextSize() {
        int subtitleTextSize  = SubtitleHelper.getTextSize(this);
        if (!fullWindows) {
            subtitleTextSize *= 0.6;
        }
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_SUBTITLE_SIZE_CHANGE, subtitleTextSize));
    }

    public PlayFragment getPlayFragment() {
        return playFragment;
    }

    private void setTvPlayUrl(String url)
    {
        setTextShow(tvPlayUrl, "播放地址：", url);
    }
}
