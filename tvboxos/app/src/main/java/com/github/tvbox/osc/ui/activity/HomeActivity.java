package com.github.tvbox.osc.ui.activity;

import android.animation.AnimatorSet;
import android.animation.IntEvaluator;
import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.animation.BounceInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.base.BaseLazyFragment;
import com.github.tvbox.osc.bean.AbsSortXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.content.OwnHomeRepository;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.ui.activity.CollectActivity;
import com.github.tvbox.osc.ui.activity.HistoryActivity;
import com.github.tvbox.osc.ui.activity.LivePlayActivity;
import com.github.tvbox.osc.ui.activity.LocalFileActivity;
import com.github.tvbox.osc.ui.activity.PushActivity;
import com.github.tvbox.osc.ui.activity.SearchActivity;
import com.github.tvbox.osc.ui.activity.SettingActivity;
import com.github.tvbox.osc.ui.adapter.HomePageAdapter;
import com.github.tvbox.osc.ui.adapter.SelectDialogAdapter;
import com.github.tvbox.osc.ui.dialog.SelectDialog;
import com.github.tvbox.osc.ui.fragment.GridFragment;
import com.github.tvbox.osc.ui.home.OwnHomeFragment;
import com.github.tvbox.osc.ui.home.OwnHomeQuickRow;
import com.github.tvbox.osc.ui.home.OwnHomeMode;
import com.github.tvbox.osc.ui.home.HomeModeController;
import com.github.tvbox.osc.ui.home.OwnHomeNavAdapter;
import com.github.tvbox.osc.ui.tv.widget.DefaultTransformer;
import com.github.tvbox.osc.ui.tv.widget.FixedSpeedScroller;
import com.github.tvbox.osc.ui.tv.widget.NoScrollViewPager;
import com.github.tvbox.osc.ui.tv.widget.ViewObj;
import com.github.tvbox.osc.ui.unlock.HiddenEntryPolicy;
import com.github.tvbox.osc.ui.unlock.HomeUnlockController;
import com.github.tvbox.osc.util.AppManager;
import com.github.tvbox.osc.util.DefaultConfig;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.FileUtils;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.HistoryHelper;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.SourceManager;
import com.github.tvbox.osc.util.focus.FocusCoordinator;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.orhanobut.hawk.Hawk;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.io.File;
import java.lang.reflect.Field;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.31：自有首页（零配置直出内容库），首页内容与播放配置彻底解耦。
 *
 * <p>首页固定读自有内容库；配置地址只服务于播放源匹配，老用户升级时后台静默 loadConfig，
 * 失败不阻塞首页。原 {@code SourceViewModel.sortResult} 观察者与 {@code skipNextUpdate}
 * 保留为降级备胎，仅当内容库连续失败且存在历史 {@code AbsSortXml} 缓存时启用。</p>
 */
public class HomeActivity extends BaseActivity {
    private LinearLayout topLayout;
    private LinearLayout contentLayout;
    private TextView tvDate;
    private TextView tvName;
    private TvRecyclerView mGridView;
    /** 站源主页模式下的「历史 / 收藏 / 直播」快捷行；自有首页模式由 OwnHomeFragment.quickRow 负责。 */
    private OwnHomeQuickRow sourceQuickRow;
    private NoScrollViewPager mViewPager;
    private SourceViewModel sourceViewModel;
    private OwnHomeNavAdapter navAdapter;
    private HomePageAdapter pageAdapter;
    /** 站源模式下的分类数据，用于主导航选中态同步筛选图标（对齐基线 MovieSort.SortData.filterSelectCount）。 */
    private List<MovieSort.SortData> sourceSortData = new ArrayList<>();
    private SelectDialog<SourceBean> mSiteSwitchDialog;
    private long menuKeyDownTime = 0;
    private static final long LONG_PRESS_THRESHOLD = 2000;
    private View currentView;
    private final List<BaseLazyFragment> fragments = new ArrayList<>();
    private boolean isDownOrUp = false;
    private boolean sortChange = false;
    private int currentSelected = 0;
    private int sortFocused = 0;
    public View sortFocusView = null;
    private boolean skipNextUpdate = false;
    private boolean ownHomeFallback = false;
    private int contentFailures = 0;
    private final Handler mHandler = new Handler();
    private long mExitTime = 0;
    private boolean eventBusRegistered = false;
    private HomeUnlockController unlockController;
    /** D3：顶栏展开/收起动画句柄，重复切换前先取消旧动画并同步 topHide 状态。 */
    private AnimatorSet topAnimatorSet;
    /** v3.1.39：主页模式状态机（偏好持久化，与进程内解锁态独立）。 */
    private HomeModeController homeModeController;

    private final Runnable mRunnable = new Runnable() {
        @SuppressLint("SetTextI18n")
        @Override
        public void run() {
            Date date = new Date();
            SimpleDateFormat timeFormat = new SimpleDateFormat("yyyy/MM/dd  E  HH:mm", Locale.CHINA);
            tvDate.setText(timeFormat.format(date));
            mHandler.postDelayed(this, 1000);
        }
    };
    private final Runnable refreshTopInfoTextSizeRunnable = new Runnable() {
        @Override
        public void run() {
            refreshTopInfoTextSize();
        }
    };
    private final Runnable refreshTopLayoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (topLayout == null || isActivityUnavailable() || currentSelected != 0 || topHide != 0) {
                return;
            }
            hideSysBar();
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) topLayout.getLayoutParams();
            params.topMargin = AutoSizeUtils.mm2px(HomeActivity.this, 10.0f);
            params.height = AutoSizeUtils.mm2px(HomeActivity.this, 50.0f);
            topLayout.setLayoutParams(params);
            topLayout.setAlpha(1.0f);
            refreshTopInfoTextSize();
            topLayout.requestLayout();
        }
    };
    private final Runnable mDataRunnable = new Runnable() {
        @Override
        public void run() {
            if (!sortChange) return;
            sortChange = false;
            if (sortFocused < 0 || sortFocused >= fragments.size()) return;
            BaseLazyFragment baseLazyFragment = fragments.get(sortFocused);
            if (sortFocused != currentSelected) {
                currentSelected = sortFocused;
                mViewPager.setCurrentItem(sortFocused, false);
                changeTop(sortFocused != 0);
                applySourceQuickRow();
            }
        }
    };

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_home;
    }

    @Override
    protected boolean shouldRefreshAutoSize() {
        return true;
    }

    boolean useCacheConfig = true;
    private boolean skipAutoLive = false;

    @Override
    protected void init() {
        EventBus.getDefault().register(this);
        eventBusRegistered = true;
        ControlManager.get().startServer();
        initView();
        initViewModel();
        Intent intent = getIntent();
        if (intent != null && intent.getExtras() != null) {
            Bundle bundle = intent.getExtras();
            if (bundle.containsKey("useCache")) {
                useCacheConfig = bundle.getBoolean("useCache", true);
                skipAutoLive = useCacheConfig;
            }
        }
        HiddenEntryPolicy.applyHome(this);
        if (homeModeController == null) homeModeController = createHomeModeController();
        initData();
    }

    private void initView() {
        this.topLayout = findViewById(R.id.topLayout);
        this.tvDate = findViewById(R.id.tvDate);
        this.tvName = findViewById(R.id.tvName);
        this.contentLayout = findViewById(R.id.contentLayout);
        this.mGridView = findViewById(R.id.mGridView);
        this.sourceQuickRow = findViewById(R.id.sourceQuickRow);
        this.mViewPager = findViewById(R.id.mViewPager);
        this.sourceQuickRow.setNextFocusUp(R.id.mGridView);
        this.sourceQuickRow.setNextFocusDown(R.id.mGridView);
        this.sourceQuickRow.setListener(quick -> {
            if (isActivityUnavailable()) return;
            Class<?> target = null;
            if (quick == null) return;
            switch (quick) {
                case HISTORY:
                    target = HistoryActivity.class;
                    break;
                case LIVE:
                    target = LivePlayActivity.class;
                    break;
                case SEARCH:
                    target = SearchActivity.class;
                    break;
                case CONFIG:
                case LINE:
                case SETTING:
                    target = SettingActivity.class;
                    break;
                case LOCAL:
                    target = SettingActivity.class;
                    break;
                case FAVORITE:
                    target = CollectActivity.class;
                    break;
                case PUSH:
                    target = PushActivity.class;
                    break;
                default:
                    break;
            }
            if (target != null) startActivity(new Intent(mContext, target));
        });
        this.navAdapter = new OwnHomeNavAdapter();
        this.mGridView.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));
        // v3.1.41：主导航胶囊横向间距 10dp → 4dp（AutoSize 缩放后 10dp 间隙过大）
        this.mGridView.setSpacingWithMargins(0, AutoSizeUtils.dp2px(this.mContext, 4.0f));
        this.mGridView.setAdapter(this.navAdapter);
        navAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                mGridView.post(() -> {
                    View firstChild = Objects.requireNonNull(mGridView.getLayoutManager()).findViewByPosition(0);
                    if (firstChild != null) {
                        mGridView.setSelectedPosition(0);
                        firstChild.requestFocus();
                    }
                });
            }
        });
        this.mGridView.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView tvRecyclerView, View view, int position) {
                if (view != null && !HomeActivity.this.isDownOrUp) {
                    mHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            TextView textView = view.findViewById(R.id.tvTitle);
                            textView.getPaint().setFakeBoldText(false);
                            if (sortFocused == p) {
                                view.animate().scaleX(1.0f).scaleY(1.0f)
                                        .setInterpolator(new BounceInterpolator()).setDuration(300).start();
                                textView.setTextColor(HomeActivity.this.getResources().getColor(R.color.color_FFFFFF));
                            } else {
                                view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(300).start();
                                textView.setTextColor(HomeActivity.this.getResources().getColor(R.color.color_BBFFFFFF));
                                View filter = view.findViewById(R.id.tvFilter);
                                if (filter != null) filter.setVisibility(View.GONE);
                                View filterColor = view.findViewById(R.id.tvFilterColor);
                                if (filterColor != null) filterColor.setVisibility(View.GONE);
                            }
                            textView.invalidate();
                        }

                        public final int p = position;
                    }, 10);
                }
            }

            @Override
            public void onItemSelected(TvRecyclerView tvRecyclerView, View view, int position) {
                if (view != null) {
                    HomeActivity.this.currentView = view;
                    HomeActivity.this.isDownOrUp = false;
                    HomeActivity.this.sortChange = true;
                    view.animate().scaleX(1.0f).scaleY(1.0f)
                            .setInterpolator(new BounceInterpolator()).setDuration(300).start();
                    TextView textView = view.findViewById(R.id.tvTitle);
                    textView.getPaint().setFakeBoldText(true);
                    textView.setTextColor(HomeActivity.this.getResources().getColor(R.color.color_FFFFFF));
                    textView.invalidate();
                    BaseLazyFragment selected = position >= 0 && position < fragments.size()
                            ? fragments.get(position) : null;
                    if (selected instanceof OwnHomeFragment) {
                        showFilterIcon(((OwnHomeFragment) selected).getFilterSelectCount());
                    } else if (position >= 0 && position < sourceSortData.size()
                            && sourceSortData.get(position) != null) {
                        showFilterIcon(sourceSortData.get(position).filterSelectCount());
                    }
                    HomeActivity.this.sortFocusView = view;
                    HomeActivity.this.sortFocused = position;
                    mHandler.removeCallbacks(mDataRunnable);
                    mHandler.postDelayed(mDataRunnable, 200);
                }
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {
                if (itemView != null && currentSelected == position
                        && position >= 0 && position < fragments.size()) {
                    BaseLazyFragment fragment = fragments.get(position);
                    if (fragment instanceof GridFragment) {
                        // 站源主页：点击当前分类弹出原版筛选面板（v3.1.37 自有首页合流时遗漏恢复）
                        ((GridFragment) fragment).showFilter();
                    } else if (fragment instanceof OwnHomeFragment) {
                        ((OwnHomeFragment) fragment).showFilter();
                    }
                }
            }
        });

        this.mGridView.setOnInBorderKeyEventListener(new TvRecyclerView.OnInBorderKeyEventListener() {
            @Override
            public boolean onInBorderKeyEvent(int direction, View view) {
                if (direction == View.FOCUS_UP) {
                    BaseLazyFragment f = focusedFragment();
                    if (f instanceof GridFragment) {
                        ((GridFragment) f).forceRefresh();
                        return true;
                    }
                    if (f instanceof OwnHomeFragment) {
                        ((OwnHomeFragment) f).forceReload();
                        return true;
                    }
                }
                return false;
            }
        });
        // S1：LoadSir 只包内容区 mViewPager，避免 loading 时把 mGridView / sourceQuickRow 一并置 GONE
        // 导致遥控器全方向键与 OK 键无可聚焦目标
        setLoadSir(this.mViewPager);
    }

    /** 审查 N3：安全取当前频道对应的 Fragment（fragments 可能尚未填充或越界）。 */
    private BaseLazyFragment focusedFragment() {
        if (fragments == null || fragments.isEmpty()) return null;
        if (sortFocused < 0 || sortFocused >= fragments.size()) return null;
        return fragments.get(sortFocused);
    }

    /**
     * 动态标题「片单 | 当前配置线路名」：只读已持久化的配置名，不入库也不写死任何 URL / 端口；
     * 未配置或读不到名称时回落 {@code own_home_title}（片单 | NEWTVBOX）。
     */
    private String currentHomeTitle() {
        String fallback = getString(R.string.own_home_title);
        try {
            String current = Hawk.get(HawkConfig.API_URL, "");
            String name = HistoryHelper.getApiLineName(current);
            if (looksLikeUrl(name)) {
                name = "";
                ArrayList<String> apiLines = Hawk.get(HawkConfig.API_LINE_LIST, new ArrayList<String>());
                if (apiLines != null) {
                    for (String line : apiLines) {
                        if (!TextUtils.isEmpty(current)
                                && current.equals(HistoryHelper.getApiLineUrl(line))) {
                            name = HistoryHelper.getApiLineName(line);
                            break;
                        }
                    }
                }
            }
            if (TextUtils.isEmpty(name) || looksLikeUrl(name)) return fallback;
            return "片单 | " + name;
        } catch (Throwable th) {
            return fallback;
        }
    }

    private static boolean looksLikeUrl(String s) {
        if (TextUtils.isEmpty(s)) return false;
        String low = s.trim().toLowerCase(Locale.ROOT);
        return low.startsWith("http://") || low.startsWith("https://");
    }

    /** 由 HiddenEntryPolicy 调用：隐藏配置机制已撤销，无条件恢复基线标题与单击清缓存 / 长按进设置。 */
    public void applyHiddenHomeState() {
        applySourceQuickRow();
        if (tvName == null) return;
        tvName.clearAnimation();
        if (unlockController != null) {
            unlockController.destroy();
            unlockController = null;
        }
        tvName.setText(currentHomeTitle());
        tvName.setFocusable(false);
        tvName.setFocusableInTouchMode(false);
        // 基线单击清缓存 / 长按进设置：标题不可聚焦，原生单击不受两步确认影响
        tvName.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            SourceBean home = ApiConfig.get().getHomeSourceBean();
            String spider = ApiConfig.get().getSpider();
            if (home != null && spider != null && !spider.isEmpty()) {
                String jar = home.getJar() == null ? "" : home.getJar();
                String jarUrl = !jar.isEmpty() ? jar : spider;
                String jarSource = jarUrl.split(";md5;")[0];
                File cspCacheDir = new File(FileUtils.getFilePath() + "/csp/" + MD5.string2MD5(jarSource) + ".jar");
                File jarCacheDir = new File(FileUtils.getCachePath() + "/jar/" + MD5.string2MD5(jarSource) + ".jar");
                File jarFullCacheDir = new File(FileUtils.getCachePath() + "/jar/" + MD5.string2MD5(jarUrl) + ".jar");
                Toast.makeText(mContext, "缓存已清除", Toast.LENGTH_LONG).show();
                new Thread(() -> {
                    try {
                        FileUtils.deleteFile(cspCacheDir);
                        FileUtils.deleteFile(jarCacheDir);
                        FileUtils.deleteFile(jarFullCacheDir);
                        FileUtils.clearSpiderCacheFiles();
                        ApiConfig.get().clearSpiderCache();
                        refreshHome();
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }).start();
            } else {
                jumpActivity(SettingActivity.class);
            }
        });
        tvName.setOnLongClickListener(v -> {
            jumpActivity(SettingActivity.class);
            return true;
        });
    }

    /** 站源主模式仅主页 tab（第 0 项）显示「历史 / 收藏 / 直播」快捷行；其它分类与自有首页模式隐藏。 */
    private void applySourceQuickRow() {
        if (sourceQuickRow == null) return;
        boolean show = isManualSourceMode() && currentSelected == 0;
        sourceQuickRow.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void initViewModel() {
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        // 保留原观察者与 skipNextUpdate 作为内容库连续失败时的降级备胎
        sourceViewModel.sortResult.observe(this, new Observer<AbsSortXml>() {
            @Override
            public void onChanged(AbsSortXml absXml) {
                if (skipNextUpdate) {
                    skipNextUpdate = false;
                    return;
                }
                boolean manualSource = isManualSourceMode();
                if (!ownHomeFallback && !manualSource) return;
                if (!homeSortLoading && !"__fallback__".equals(loadingSourceKey)) return;
                SourceBean home = ApiConfig.get().getHomeSourceBean();
                List<MovieSort.SortData> newSortData;
                if (absXml != null && absXml.classes != null && absXml.classes.sortList != null) {
                    newSortData = DefaultConfig.adjustSort(
                            home == null ? "" : home.getKey(), absXml.classes.sortList, true);
                } else {
                    newSortData = DefaultConfig.adjustSort(
                            home == null ? "" : home.getKey(), new ArrayList<>(), true);
                }
                homeSortLoading = false;
                loadingSourceKey = null;
                if (manualSource && newSortData.isEmpty()) {
                    // 不先 clearHomePages()：避免空导航断焦点链
                    if (homeModeController != null) homeModeController.onSortEmpty();
                    return;
                }
                showSuccess();
                clearHomePages();
                updateSortData(newSortData);
                initLegacyViewPager(absXml);
                // 审查 #5：降级/站源模式只切内容区，不覆盖「片单 | NEWTVBOX」标题与 8 连击视觉入口
                if (manualSource && homeModeController != null) homeModeController.onSourceModeEnter();
                applySourceQuickRow();
            }
        });
    }

    private boolean dataInitOk = false;
    private boolean homeSortLoading = false;
    private String loadingSourceKey = null;

    /** 按 HOME_MODE 分支：默认站源主页，前置未就绪时视觉回落自有片单并 pending，配置就绪后自动续接。 */
    private void initData() {
        showSuccess();
        if (homeModeController == null) homeModeController = createHomeModeController();
        homeModeController.onInit();
        HiddenEntryPolicy.applyHome(this);
        if (dataInitOk) {
            checkContentLibraryFallback();
            return;
        }
        dataInitOk = true;
        // P11：已在手动 SOURCE 模式时 loadConfigThenRequestSourceSort 会自行加载，避免启动双 loadConfig 链
        if (!isManualSourceMode()) loadConfigSilentlyForPlayback();
        checkContentLibraryFallback();
    }

    private void buildOwnHome() {
        clearHomePages();
        List<OwnHomeNavAdapter.NavItem> items = OwnHomeNavAdapter.defaultItems();
        navAdapter.setNewData(items);
        for (OwnHomeNavAdapter.NavItem item : items) {
            fragments.add(OwnHomeFragment.newInstance(item.mode, item.group, item.label));
        }
        pageAdapter = new HomePageAdapter(getSupportFragmentManager(), fragments);
        try {
            Field field = ViewPager.class.getDeclaredField("mScroller");
            field.setAccessible(true);
            FixedSpeedScroller scroller = new FixedSpeedScroller(mContext, new AccelerateInterpolator());
            field.set(mViewPager, scroller);
            scroller.setmDuration(300);
        } catch (Exception ignored) {
        }
        mViewPager.setPageTransformer(true, new DefaultTransformer());
        mViewPager.setAdapter(pageAdapter);
        mViewPager.setCurrentItem(currentSelected, false);
    }

    /** 老用户升级：后台静默 loadConfig / jar 仅供播放匹配，失败不阻塞首页。 */
    private void loadConfigSilentlyForPlayback() {
        String api = Hawk.get(HawkConfig.API_URL, "");
        if (api.isEmpty()) return;
        ApiConfig.get().loadConfig(useCacheConfig, new ApiConfig.LoadConfigCallback() {
            @Override
            public void success() {
                String spider = ApiConfig.get().getSpider();
                if (!spider.isEmpty()) {
                    ApiConfig.get().loadJar(useCacheConfig, spider, new ApiConfig.LoadConfigCallback() {
                        @Override
                        public void success() {
                            if (homeModeController != null) homeModeController.onConfigApplied();
                        }

                        @Override
                        public void notice(String msg) {
                        }

                        @Override
                        public void error(String msg) {
                            LOG.i("own-home-silent-jar-error:" + msg);
                            if (homeModeController != null) homeModeController.onConfigApplied();
                        }
                    });
                } else if (homeModeController != null) {
                    homeModeController.onConfigApplied();
                }
            }

            @Override
            public void notice(String msg) {
            }

            @Override
            public void error(String msg) {
                LOG.i("own-home-silent-config-error:" + msg);
            }
        }, HomeActivity.this);
    }

    public boolean isManualSourceMode() {
        return homeModeController != null && homeModeController.isManualSourceMode();
    }

    private HomeModeController createHomeModeController() {
        return new HomeModeController(new HomeModeController.Host() {
            @Override
            public void showSuccess() {
                HomeActivity.this.showSuccess();
            }

            @Override
            public void showLoading() {
                HomeActivity.this.showLoading();
            }

            @Override
            public void resetHomeFocus() {
                HomeActivity.this.resetHomeFocus();
            }

            @Override
            public void buildOwnHome() {
                HomeActivity.this.buildOwnHome();
            }

            @Override
            public void loadConfigThenRequestSourceSort() {
                HomeActivity.this.loadConfigThenRequestSourceSort();
            }

            @Override
            public void cancelPendingSort() {
                HomeActivity.this.cancelPendingSort();
            }

            @Override
            public void checkContentLibraryFallback() {
                HomeActivity.this.checkContentLibraryFallback();
            }

            @Override
            public void setSkipNextUpdate() {
                HomeActivity.this.setSkipNextUpdate();
            }

            @Override
            public void toast(int resId) {
                HomeActivity.this.toast(resId);
            }

            @Override
            public boolean isActivityUnavailable() {
                return HomeActivity.this.isActivityUnavailable();
            }
        });
    }

    private void resetHomeFocus() {
        // 先屏蔽任何在途 sortResult，顺序不可颠倒：清页 → 展开顶栏（同步 topHide）→ 重绑标题 8 连击
        skipNextUpdate = true;
        clearHomePages();
        if (topHide != 0) changeTop(false);
        HiddenEntryPolicy.applyHome(this);
    }

    private void loadConfigThenRequestSourceSort() {
        if (isActivityUnavailable()) return;
        String api = HomeModeController.currentApiUrl();
        if (api.isEmpty()) {
            LOG.i("home-mode-config-error:api empty");
            if (homeModeController != null) homeModeController.onUnavailable();
            return;
        }
        ApiConfig.get().loadConfig(useCacheConfig, new ApiConfig.LoadConfigCallback() {
            @Override
            public void success() {
                if (isActivityUnavailable()) return;
                String spider = ApiConfig.get().getSpider();
                if (!spider.isEmpty()) {
                    ApiConfig.get().loadJar(useCacheConfig, spider, new ApiConfig.LoadConfigCallback() {
                        @Override
                        public void success() {
                            requestSourceHome();
                        }

                        @Override
                        public void notice(String msg) {
                        }

                        @Override
                        public void error(String msg) {
                            LOG.i("home-mode-jar-error:" + msg);
                            requestSourceHome();
                        }
                    });
                } else {
                    requestSourceHome();
                }
            }

            @Override
            public void notice(String msg) {
            }

            @Override
            public void error(String msg) {
                LOG.i("home-mode-config-error:" + msg);
                if (!isActivityUnavailable() && homeModeController != null) {
                    homeModeController.onUnavailable();
                }
            }
        }, HomeActivity.this);
    }

    private void requestSourceHome() {
        if (isActivityUnavailable() || !isManualSourceMode()) return;
        SourceBean home = ApiConfig.get().getHomeSourceBean();
        if (home == null || TextUtils.isEmpty(home.getKey())) {
            // P2：空 home key 与「站源返回空分类」区分，保留偏好 + pending + 引导 Toast
            if (homeModeController != null) homeModeController.onUnavailable();
            return;
        }
        loadingSourceKey = home.getKey();
        homeSortLoading = true;
        skipNextUpdate = false;
        sourceViewModel.getSort(loadingSourceKey);
    }

    private void cancelPendingSort() {
        homeSortLoading = false;
        loadingSourceKey = null;
    }

    private void setSkipNextUpdate() {
        skipNextUpdate = true;
    }

    private void toast(int resId) {
        if (!isActivityUnavailable()) {
            Toast.makeText(mContext, resId, Toast.LENGTH_SHORT).show();
        }
    }

    /** 内容库连续失败且存在历史 AbsSortXml 缓存时才启用原 sortResult 降级备胎。 */
    private void checkContentLibraryFallback() {
        // 优先级铁律：手动站源主页禁用内容库自动降级备胎
        if (isManualSourceMode()) return;
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                Map<String, Integer> groups = OwnHomeRepository.probeHotGroups();
                boolean failed = groups == null || groups.isEmpty();
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isActivityUnavailable()) return;
                        if (!failed) {
                            contentFailures = 0;
                            return;
                        }
                        contentFailures++;
                        if (contentFailures >= 2) tryEnableLegacyFallback();
                    }
                });
            }
        });
    }

    private void tryEnableLegacyFallback() {
        if (ownHomeFallback) return;
        String api = Hawk.get(HawkConfig.API_URL, "");
        if (api.isEmpty()) return;
        SourceBean home = ApiConfig.get().getHomeSourceBean();
        if (home == null || home.getKey() == null) return;
        AbsSortXml cached = SourceViewModel.peekSortCache(home.getKey());
        if (cached == null || cached.classes == null || cached.classes.sortList == null
                || cached.classes.sortList.isEmpty()) return;
        ownHomeFallback = true;
        loadingSourceKey = "__fallback__";
        homeSortLoading = true;
        showLoading();
        sourceViewModel.getSort(home.getKey());
    }

    private void initLegacyViewPager(AbsSortXml absXml) {
        if (sortAdapterDataEmpty()) return;
        pageAdapter = new HomePageAdapter(getSupportFragmentManager(), fragments);
        mViewPager.setAdapter(pageAdapter);
        mViewPager.setCurrentItem(currentSelected, false);
    }

    private boolean sortAdapterDataEmpty() {
        return navAdapter.getData().isEmpty();
    }

    private void clearHomePages() {
        mHandler.removeCallbacks(mDataRunnable);
        currentSelected = 0;
        sortFocused = 0;
        sortChange = false;
        sortFocusView = null;
        currentView = null;
        sourceSortData.clear();
        if (pageAdapter != null) {
            mViewPager.setAdapter(null);
            pageAdapter.removeAll();
            pageAdapter = null;
        } else if (!fragments.isEmpty()) {
            fragments.clear();
        }
    }

    private void updateSortData(List<MovieSort.SortData> newSortData) {
        if (newSortData == null) {
            newSortData = new ArrayList<>();
        }
        sourceSortData.clear();
        sourceSortData.addAll(newSortData);
        List<MovieSort.SortData> oldSortData = new ArrayList<>();
        for (OwnHomeNavAdapter.NavItem item : navAdapter.getData()) {
            MovieSort.SortData d = new MovieSort.SortData();
            d.id = item.key;
            d.name = item.label;
            oldSortData.add(d);
        }
        if (oldSortData.isEmpty() || newSortData.isEmpty()
                || oldSortData.get(0) == null || newSortData.get(0) == null
                || !"my0".equals(oldSortData.get(0).id) || !"my0".equals(newSortData.get(0).id)) {
            fragments.clear();
            for (MovieSort.SortData d : newSortData) {
                fragments.add(GridFragment.newInstance(d));
            }
            navAdapter.setNewData(convertLegacySorts(newSortData));
            return;
        }
        fragments.clear();
        for (MovieSort.SortData d : newSortData) {
            fragments.add(GridFragment.newInstance(d));
        }
        navAdapter.setNewData(convertLegacySorts(newSortData));
    }

    private static List<OwnHomeNavAdapter.NavItem> convertLegacySorts(List<MovieSort.SortData> data) {
        List<OwnHomeNavAdapter.NavItem> out = new ArrayList<>();
        for (MovieSort.SortData d : data) {
            out.add(new OwnHomeNavAdapter.NavItem(d.id, d.name, OwnHomeMode.HOT, d.id, false));
        }
        return out;
    }

    @SuppressLint("NotifyDataSetChanged")
    @Override
    public void onBackPressed() {
        if (homeSortLoading) {
            homeSortLoading = false;
            loadingSourceKey = null;
            return;
        }
        if (isLoading()) {
            refreshEmpty();
            return;
        }
        if (fragments.isEmpty() || sortFocused < 0 || sortFocused >= fragments.size()) {
            doExit();
            return;
        }
        BaseLazyFragment f = fragments.get(sortFocused);
        if (f instanceof GridFragment && ((GridFragment) f).restoreView()) {
            return;
        }
        if (sortFocusView != null && !sortFocusView.isFocused()) {
            sortFocusView.requestFocus();
        } else if (sortFocused != 0) {
            mGridView.setSelection(0);
        } else {
            doExit();
        }
    }

    private void doExit() {
        if (System.currentTimeMillis() - mExitTime < 2000) {
            AppManager.getInstance().finishAllActivity();
            unregisterEventBus();
            ControlManager.get().stopServer();
            finish();
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(0);
        } else {
            mExitTime = System.currentTimeMillis();
            Toast.makeText(mContext, "再按一次返回键退出应用", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // D4：回到首页仅复位 8 连击进程内临时态；持久已配置态绝不复位，锁定态由 applyHome 维持 8 连击入口
        HiddenEntryPolicy.reset();
        HiddenEntryPolicy.applyHome(this);
        refreshTopInfoTextSize();
        mHandler.removeCallbacks(refreshTopInfoTextSizeRunnable);
        mHandler.postDelayed(refreshTopInfoTextSizeRunnable, 350);
        mHandler.removeCallbacks(refreshTopLayoutRunnable);
        mHandler.postDelayed(refreshTopLayoutRunnable, 450);
        mHandler.post(mRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        mHandler.removeCallbacks(refreshTopInfoTextSizeRunnable);
        mHandler.removeCallbacks(refreshTopLayoutRunnable);
        mHandler.removeCallbacks(mRunnable);
    }

    private void refreshTopInfoTextSize() {
        if (tvName == null || tvDate == null) return;
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.ts_30));
        tvDate.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.ts_26));
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void refresh(RefreshEvent event) {
        if (event.type == RefreshEvent.TYPE_FILTER_CHANGE) {
            if (currentView != null) showFilterIcon((int) event.obj);
        } else if (event.type == RefreshEvent.TYPE_HOME_SOURCE_CHANGE) {
            refreshHome(false);
        } else if (event.type == RefreshEvent.TYPE_HOME_MODE_CHANGE) {
            if (homeModeController != null && event.obj instanceof Integer) {
                homeModeController.applyMode((Integer) event.obj);
            }
            applySourceQuickRow();
        } else if (event.type == RefreshEvent.TYPE_CONFIG_APPLIED) {
            if (homeModeController != null) homeModeController.onConfigApplied();
            if (tvName != null) tvName.setText(currentHomeTitle());
        }
    }

    private void showFilterIcon(int count) {
        if (currentView == null) return;
        boolean visible = count > 0;
        currentView.findViewById(R.id.tvFilterColor).setVisibility(visible ? View.VISIBLE : View.GONE);
        currentView.findViewById(R.id.tvFilter).setVisibility(visible ? View.GONE : View.VISIBLE);
    }

    byte topHide = 0;

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (topHide < 0) return false;
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                menuKeyDownTime = System.currentTimeMillis();
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                long pressDuration = System.currentTimeMillis() - menuKeyDownTime;
                if (pressDuration >= LONG_PRESS_THRESHOLD) {
                    jumpActivity(SettingActivity.class);
                } else {
                    showSiteSwitch();
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    void showSiteSwitch() {
        if (isActivityUnavailable()) return;
        List<SourceBean> sites = new ArrayList<>(ApiConfig.get().getSwitchSourceBeanList());
        SourceBean manage = new SourceBean();
        manage.setKey("__channel_manage__");
        manage.setName("⚙ 频道管理 / 不常用频道（" + SourceManager.getHiddenSources().size() + " 个）");
        sites.add(0, manage);
        String homeKey = ApiConfig.get().getHomeSourceBean().getKey();
        int select = 0;
        for (int i = 1; i < sites.size(); i++) {
            if (sites.get(i).getKey() != null && sites.get(i).getKey().equals(homeKey)) {
                select = i;
                break;
            }
        }
        if (select == 0 && sites.size() > 1) select = 1;
        if (mSiteSwitchDialog == null) {
            mSiteSwitchDialog = new SelectDialog<>(HomeActivity.this);
            TvRecyclerView tvRecyclerView = mSiteSwitchDialog.findViewById(R.id.list);
            if (tvRecyclerView == null) {
                mSiteSwitchDialog = null;
                return;
            }
            int spanCount = (int) Math.floor(sites.size() / 20.0);
            spanCount = Math.min(spanCount, 2);
            tvRecyclerView.setLayoutManager(new V7GridLayoutManager(mSiteSwitchDialog.getContext(), spanCount + 1));
            ConstraintLayout cl_root = mSiteSwitchDialog.findViewById(R.id.cl_root);
            if (cl_root != null) {
                ViewGroup.LayoutParams clp = cl_root.getLayoutParams();
                if (clp != null) {
                    clp.width = AutoSizeUtils.mm2px(mSiteSwitchDialog.getContext(), 380 + 200 * spanCount);
                }
            }
            mSiteSwitchDialog.setTip("选择首页源（首项进入频道管理；长按站点移入不常用）");
        }
        mSiteSwitchDialog.setAdapter(new SelectDialogAdapter.SelectDialogInterface<SourceBean>() {
            @Override
            public void click(SourceBean value, int pos) {
                dismissSiteSwitchDialog();
                if (value != null && "__channel_manage__".equals(value.getKey())) {
                    jumpActivity(SourceManageActivity.class);
                    return;
                }
                if (value == null || !isManualSourceMode()) return;
                ApiConfig.get().setSourceBean(value);
                refreshHome(false);
            }

            @Override
            public String getDisplay(SourceBean val) {
                return val == null ? "" : val.getName();
            }
        }, new DiffUtil.ItemCallback<SourceBean>() {
            @Override
            public boolean areItemsTheSame(@NonNull SourceBean oldItem, @NonNull SourceBean newItem) {
                return oldItem != null && newItem != null && oldItem.getKey() != null
                        && oldItem.getKey().equals(newItem.getKey());
            }

            @Override
            public boolean areContentsTheSame(@NonNull SourceBean oldItem, @NonNull SourceBean newItem) {
                return oldItem != null && newItem != null && oldItem.getKey() != null
                        && oldItem.getKey().equals(newItem.getKey());
            }
        }, sites, select, new SelectDialogAdapter.OnItemLongClick<SourceBean>() {
            @Override
            public void longClick(SourceBean value, int pos) {
                if (value == null || "__channel_manage__".equals(value.getKey())) {
                    dismissSiteSwitchDialog();
                    jumpActivity(SourceManageActivity.class);
                    return;
                }
                if (SourceManager.getVisibleSources().size() <= 1) {
                    Toast.makeText(mContext, "至少保留一个显示频道", Toast.LENGTH_SHORT).show();
                    return;
                }
                boolean isHome = homeKey != null && homeKey.equals(value.getKey());
                SourceManager.hide(value.getKey());
                dismissSiteSwitchDialog();
                Toast.makeText(mContext, "已移入不常用频道：" + value.getName(), Toast.LENGTH_SHORT).show();
                if (isHome) {
                    refreshHome(false);
                }
            }
        });
        if (!mSiteSwitchDialog.isShowing()) {
            mSiteSwitchDialog.show();
        }
    }

    private void dismissSiteSwitchDialog() {
        if (mSiteSwitchDialog != null) {
            if (mSiteSwitchDialog.isShowing()) {
                mSiteSwitchDialog.dismiss();
            }
            mSiteSwitchDialog = null;
        }
    }

    private void refreshHome() {
        refreshHome(true);
    }

    private void changeTop(boolean hide) {
        boolean wasHidden = topHide != 0;
        // R2：同向重入直接返回，不打断在途动画，保证顶栏最终 height/alpha 与 topHide 一致
        if (hide == wasHidden) return;
        // D3：仅在状态确实变化时才取消旧动画并同步状态
        if (topAnimatorSet != null) {
            topAnimatorSet.cancel();
            topAnimatorSet = null;
        }
        topHide = (byte) (hide ? 1 : 0);
        ViewObj viewObj = new ViewObj(topLayout, (ViewGroup.MarginLayoutParams) topLayout.getLayoutParams());
        final AnimatorSet animatorSet = new AnimatorSet();
        topAnimatorSet = animatorSet;
        animatorSet.addListener(new android.animation.Animator.AnimatorListener() {
            @Override
            public void onAnimationStart(android.animation.Animator animation) {
            }

            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (topAnimatorSet == animatorSet) topAnimatorSet = null;
            }

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                if (topAnimatorSet == animatorSet) topAnimatorSet = null;
            }

            @Override
            public void onAnimationRepeat(android.animation.Animator animation) {
            }
        });
        if (hide) {
            // M4：收起顶栏时标题不可聚焦并复位 8 连击计数，避免误触不可见标题
            if (unlockController != null) unlockController.reset();
            if (tvName != null) {
                tvName.clearFocus();
                tvName.setFocusable(false);
                tvName.setFocusableInTouchMode(false);
            }
            animatorSet.playTogether(ObjectAnimator.ofObject(viewObj, "marginTop", new IntEvaluator(),
                            AutoSizeUtils.mm2px(this.mContext, 10.0f),
                            AutoSizeUtils.mm2px(this.mContext, 0.0f)),
                    ObjectAnimator.ofObject(viewObj, "height", new IntEvaluator(),
                            AutoSizeUtils.mm2px(this.mContext, 50.0f),
                            AutoSizeUtils.mm2px(this.mContext, 1.0f)),
                    ObjectAnimator.ofFloat(this.topLayout, "alpha", 1.0f, 0.0f));
            animatorSet.setDuration(200);
            animatorSet.start();
        } else {
            // 隐藏配置机制已撤销：HiddenEntryPolicy.isVisible() 恒 true，标题保持不可聚焦
            if (tvName != null && !HiddenEntryPolicy.isVisible()) {
                tvName.setFocusable(true);
                tvName.setFocusableInTouchMode(true);
            }
            animatorSet.playTogether(ObjectAnimator.ofObject(viewObj, "marginTop", new IntEvaluator(),
                            AutoSizeUtils.mm2px(this.mContext, 0.0f),
                            AutoSizeUtils.mm2px(this.mContext, 10.0f)),
                    ObjectAnimator.ofObject(viewObj, "height", new IntEvaluator(),
                            AutoSizeUtils.mm2px(this.mContext, 1.0f),
                            AutoSizeUtils.mm2px(this.mContext, 50.0f)),
                    ObjectAnimator.ofFloat(this.topLayout, "alpha", 0.0f, 1.0f));
            animatorSet.setDuration(200);
            animatorSet.start();
        }
    }

    @Override
    protected void onDestroy() {
        dismissSiteSwitchDialog();
        if (topAnimatorSet != null) {
            topAnimatorSet.cancel();
            topAnimatorSet = null;
        }
        if (unlockController != null) {
            unlockController.destroy();
            unlockController = null;
        }
        // 持久已配置态绝不复位；8 连击临时态由 HomeActivity.onResume / SettingActivity 按 D4 语义复位
        mHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
        unregisterEventBus();
        if (isFinishing()) {
            ControlManager.get().stopServer();
        }
    }

    private void unregisterEventBus() {
        if (eventBusRegistered) {
            EventBus.getDefault().unregister(this);
            eventBusRegistered = false;
        }
    }

    private void refreshHome(final boolean restart) {
        if (Thread.currentThread() != android.os.Looper.getMainLooper().getThread()) {
            mHandler.post(new Runnable() {
                @Override
                public void run() {
                    refreshHome(restart);
                }
            });
            return;
        }
        if (isActivityUnavailable()) return;
        if (restart) {
            Intent intent = new Intent(getApplicationContext(), HomeActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            Bundle bundle = new Bundle();
            bundle.putBoolean("useCache", true);
            intent.putExtras(bundle);
            startActivity(intent);
            return;
        }
        if (!ownHomeFallback && !isManualSourceMode()
                && sortFocused >= 0 && sortFocused < fragments.size()) {
            BaseLazyFragment fragment = fragments.get(sortFocused);
            if (fragment instanceof OwnHomeFragment) {
                ((OwnHomeFragment) fragment).forceReload();
            }
            return;
        }
        SourceBean home = ApiConfig.get().getHomeSourceBean();
        if (home != null && !TextUtils.isEmpty(home.getKey())) {
            loadingSourceKey = home.getKey();
            homeSortLoading = true;
            skipNextUpdate = false;
            sourceViewModel.getSort(loadingSourceKey);
        } else if (isManualSourceMode() && homeModeController != null) {
            homeModeController.onUnavailable();
        }
    }

    private boolean isActivityUnavailable() {
        return isFinishing() || (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN_MR1 && isDestroyed());
    }

    private void refreshEmpty() {
        skipNextUpdate = true;
        showSuccess();
        homeSortLoading = false;
        loadingSourceKey = null;
        clearHomePages();
        showLoading();
        buildOwnHome();
        applySourceQuickRow();
    }
}
