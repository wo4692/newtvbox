package com.github.tvbox.osc.pin.ui;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.health.PlayPathResolver;
import com.github.tvbox.osc.pin.health.SourceHealth;
import com.github.tvbox.osc.pin.health.SourceHealthStore;
import com.github.tvbox.osc.pin.health.SourceHealthTester;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.pin.local.PinBindingStore;
import com.github.tvbox.osc.pin.match.ChannelEntry;
import com.github.tvbox.osc.pin.match.PinChannelMatcher;
import com.github.tvbox.osc.pin.match.PinTitleMatch;
import com.github.tvbox.osc.pin.match.SeasonGuide;
import com.github.tvbox.osc.pin.meta.MetaResolver;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.pin.person.PersonEntry;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.pin.person.TmdbPersonClient;
import com.github.tvbox.osc.pin.similar.SimilarCard;
import com.github.tvbox.osc.pin.similar.SimilarEndpoints;
import com.github.tvbox.osc.pin.similar.SimilarGridAdapter;
import com.github.tvbox.osc.pin.similar.SimilarRepository;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.pin.tmdb.TmdbPersonRef;
import com.github.tvbox.osc.pin.tmdb.TmdbSeasonBrief;
import com.github.tvbox.osc.pin.ui.adapter.PinChannelAdapter;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.activity.SettingActivity;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;
import com.github.tvbox.osc.ui.dialog.DescDialog;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.RepeatTapUnlockController;
import com.github.tvbox.osc.util.SeasonTitle;
import com.github.tvbox.osc.util.SourceManager;
import com.github.tvbox.osc.util.focus.FocusAnchor;
import com.github.tvbox.osc.util.focus.FocusCoordinator;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.0 统一影片详情页（Stremio 风格）：左栏元数据 + 右栏显示中频道的播放源列表。
 *
 * <p>所有影片点击入口（首页片单/首页推荐/搜索/快搜/片库筛选/收藏/历史）都进入本页。</p>
 *
 * <p>元数据自动判定（无手动按钮）：片库详情 → 片库搜索命中 → TMDB → 原接口数据，异步不阻塞右栏。
 * v3.1.2：右栏点击片源直接起播，绝不因播放失败从右栏移除片源。
 * v3.1.3：取消绑定提醒（云盘仅作标签）；右栏 seed 置顶唯一，其余按频道管理显示源顺序稳定插入。
 * v3.1.17：右栏点击任意片源统一进入原版 {@code DetailActivity}（左上小窗预览 + 线路 tab + 选集网格），
 * 不再自动全屏起播；左栏「导演 / 主演」为可聚焦人名标签（遥控器 OK / 鼠标点击进人物页）。</p>
 */
public class WorkDetailActivity extends BaseActivity {

    private SourceViewModel sourceViewModel;

    private ImageView ivBackdrop;
    private TextView tvTitle;
    private TextView tvAltTitle;
    private TextView tvMetaLine;
    private TextView tvOverview;
    /** 当前季简介 + 「查看全部季」链接区（电影/无季时 GONE）。 */
    private LinearLayout llSeasonInfo;
    private TextView tvSeasonTitle;
    private TextView tvSeasonOverview;
    private TextView tvViewAllSeasons;
    /** v3.1.23：演职员角色容器（编剧 / 导演 / 主演），内部由 bindPersonRow() 动态填充。 */
    private LinearLayout llWriters;
    private LinearLayout llDirectors;
    private LinearLayout llCast;
    private TextView tvChannelHeader;
    private TextView tvChannelEmpty;
    private ProgressBar pbChannelLoading;
    private TvRecyclerView rvChannels;

    private PinChannelAdapter channelAdapter;

    /**
     * v3.1.42：片源健康检测编排器（先入列后检测）。<b>任何已匹配到右栏的条目永不隐藏/折叠</b>，
     * 健康结论只用于「排序下沉 + 原因提示」，用户随时可点击试播。
     * <p>结论三态：OK / FAILED（确凿死链）/ UNVERIFIED（未验证），全部保持可见。</p>
     */
    private SourceHealthTester healthTester;
    /** v3.1.32：entryKey → 在测会话（取消/重测用）。 */
    private final HashMap<String, SourceHealthTester.Session> healthSessions =
            new HashMap<String, SourceHealthTester.Session>();
    /** v3.1.40：本代匹配是否已做过一次「空闲排序」（每代只排一次，重测后重置）。 */
    private boolean resortedForMatch;
    /** v3.1.40：延迟排序任务（onDone 400ms / 缓存全命中 300ms）。 */
    private final Runnable resortRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed || isFinishing()) return;
            resortChannelsOnce();
        }
    };

    private WorkMeta meta = new WorkMeta();
    /** v3.1.29 A2：搜索卡（WD_OVERVIEW）自带简介，MetaResolver 交付的 seed 简介为空时优先显示。 */
    private String entryOverview = "";

    private String seedSourceKey = "";
    private String seedVodId = "";
    private String seedVodName = "";
    /** v3.1.26 M4：带入源实际年份，右栏 seed 条目年份标注优先使用。 */
    private int seedYear = 0;

    private String matchedTitle = "";
    /** v3.1.9：元数据解析是否已全部结束（用于简介加载态占位，避免先闪「暂无简介」）。 */
    private boolean metaResolveDone;
    private boolean channelLoading;
    private boolean destroyed;
    /** 审查 S3：当前右栏匹配会话与代际号（取消旧会话 + 屏蔽旧回调）。 */
    private PinChannelMatcher.Session currentMatch;
    private int matchGeneration;
    /** I5：由 onProgress 缓存的可见频道总数，避免增量回调重复构造列表。 */
    private int channelTotal = 0;
    /** 审查 G4：记住已加载的封面 URL（含 scaleType 前缀），避免同一图重复 load。 */
    private String lastImageUrl = "";
    /** v3.1.30：带入源站的 pic，仅在无 TMDB/本地海报时经宽高比校验兜底展示。 */
    private String seedPosterPic = "";
    /** v3.1.3：上次从本页起播的源，返回时优先聚焦该条目。 */
    private String lastPlayedSourceKey = "";
    /** v3.1.25：上次起播条目的 vodId，用于同源自名不同 id 并列时精确回焦。 */
    private String lastPlayedVodId = "";
    /** v3.1.26：上次右栏匹配使用的身份锚点，身份/年份修订时触发重匹配。 */
    private long lastMatchedTmdbId = -1L;
    private String lastMatchedMediaType = "";
    private int lastMatchedYear = Integer.MIN_VALUE;
    /** v3.1.31：进入本页时的配置地址快照；S1 起仅在「配置已就绪」后由事件驱动更新并重算。 */
    private String lastApiUrlForMatch = "";
    /** S1：配置就绪事件在后台到达时暂存，回到前台 onResume 再重算。 */
    private boolean configAppliedPending;
    private boolean pageResumed;
    /** v3.1.4：简介页演职员无 TMDB id 时异步反查人物（seq 屏蔽过期回调 + 防重复点击）。 */
    private int personLookupSeq;
    private long lastPersonClickAt;
    /**
     * v3.1.17：演职员标签折行结构（行 → 该行的人名标签 View），顺序为 编剧 → 导演 → 主演。
     * 每次 renderMeta 重建后由 {@link #linkFocusChain()} 据此重建焦点链。
     */
    private final List<List<View>> creditRows = new ArrayList<>();
    /** 人名标签文字色（focused → 纯白 / 常态 → BBFFFFFF），与背景 selector 一致。 */
    private ColorStateList personChipTextColors;

    /** v3.1.36：简介页「相似影片」5 列海报区（后端预计算 Top10，失败纯隐藏）。 */
    private LinearLayout llSimilar;
    private TvRecyclerView rvSimilar;
    private SimilarGridAdapter similarAdapter;
    /** R1：简介页无源空态 8 连击解锁控制器（进程内态，不写 Hawk）。 */
    private RepeatTapUnlockController emptyUnlockController;
    /** 当前是否处于「未配置播放源」空态（用于 onResume 重新对齐解锁/连击模式）。 */
    private boolean emptyNoSource;
    /** v3.1.36：相似影片请求代际 + 身份去重（身份变化 / onDestroy 时 ++similarGeneration）。 */
    private int similarGeneration;
    private boolean similarRequested;
    private String lastSimilarIdentity = "";

    /** 当前季软导向三字段（Activity 级，免疫 H1 的 seed.copy() 覆盖，不污染身份态）。 */
    private ArrayList<TmdbSeasonBrief> seasons = new ArrayList<>();
    /** 驱动简介页「当前季简介」，默认最新已播季，带季入口优先入口季。 */
    private int displaySeason;
    /** 驱动右栏软导向与 L1 的 EXTRA_CANON_SEASON，默认同 displaySeason。 */
    private int guideSeason;
    /** H1：上次右栏匹配时的 meta.season，用于识别 onMeta 重放后的带季身份变化。 */
    private int lastMatchedSeason = Integer.MIN_VALUE;
    /** P0 #3：上次右栏匹配时的 guideSeason，用于识别首次进入导向态 / 切季后的重匹配。 */
    private int lastMatchedGuideSeason = Integer.MIN_VALUE;
    private static final int REQ_SEASONS = 4101;
    private static final String KEY_DISPLAY_SEASON = "wd_display_season";
    private static final String KEY_GUIDE_SEASON = "wd_guide_season";
    private static final String KEY_SEASONS = "wd_seasons";

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_work_detail;
    }

    @Override
    protected void init() {
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        // v3.1.32：health 旁路观察者（healthDetailResult/healthPlayResult），与真实详情/播放互不干扰
        healthTester = new SourceHealthTester(sourceViewModel);
        healthTester.start();
        // v3.1.40：检测队列排空（空闲）后再排一次序，保证「快/中/慢」与三大类归位
        healthTester.setIdleCallback(new SourceHealthTester.IdleCallback() {
            @Override
            public void onIdle() {
                if (destroyed || isFinishing()) return;
                if (!resortedForMatch) resortChannelsOnce();
            }
        });
        bindViews();
        readExtras();
        lastApiUrlForMatch = Hawk.get(HawkConfig.API_URL, "");
        EventBus.getDefault().register(this);
        renderMeta(meta);
        startMetaResolve();
        // v3.1.36：extras 身份就绪即发一次相似影片请求（失败纯隐藏，不阻塞右栏）
        requestSimilarIfNeeded();
        resolveBindingsThenMatch();
    }

    private void bindViews() {
        ivBackdrop = findViewById(R.id.ivBackdrop);
        tvTitle = findViewById(R.id.tvTitle);
        tvAltTitle = findViewById(R.id.tvAltTitle);
        tvMetaLine = findViewById(R.id.tvMetaLine);
        tvOverview = findViewById(R.id.tvOverview);
        llSeasonInfo = findViewById(R.id.llSeasonInfo);
        tvSeasonTitle = findViewById(R.id.tvSeasonTitle);
        tvSeasonOverview = findViewById(R.id.tvSeasonOverview);
        tvViewAllSeasons = findViewById(R.id.tvViewAllSeasons);
        llWriters = findViewById(R.id.llWriters);
        llDirectors = findViewById(R.id.llDirectors);
        llCast = findViewById(R.id.llCast);
        tvChannelHeader = findViewById(R.id.tvChannelHeader);
        tvChannelEmpty = findViewById(R.id.tvChannelEmpty);
        pbChannelLoading = findViewById(R.id.pbChannelLoading);
        rvChannels = findViewById(R.id.rvChannels);
        llSimilar = findViewById(R.id.llSimilar);
        rvSimilar = findViewById(R.id.rvSimilar);

        rvSimilar.setHasFixedSize(true);
        // Top10 两行定高，不嵌套滚动，不挤占右栏片源
        rvSimilar.setNestedScrollingEnabled(false);
        rvSimilar.setLayoutManager(new V7GridLayoutManager(mContext, SimilarGridAdapter.COLUMNS));
        similarAdapter = new SimilarGridAdapter();
        similarAdapter.setListener(new SimilarGridAdapter.Listener() {
            @Override
            public void onSimilarClick(SimilarCard card) {
                if (destroyed || isFinishing()) return;
                WorkEntry.openFromSimilar(mContext, card, WorkEntry.FROM_SIMILAR);
            }
        });
        rvSimilar.setAdapter(similarAdapter);

        rvChannels.setHasFixedSize(false);
        rvChannels.setLayoutManager(new V7LinearLayoutManager(mContext, 1, false));
        channelAdapter = new PinChannelAdapter();
        FocusAnchor.setKeyExtractor(channelAdapter, new FocusAnchor.KeyExtractor() {
            @Override
            public String keyOf(Object item, int position, View focusedView) {
                if (!(item instanceof ChannelEntry)) return null;
                ChannelEntry entry = (ChannelEntry) item;
                return (entry.sourceKey == null ? "" : entry.sourceKey)
                        + "|" + (entry.vodId == null ? "" : entry.vodId);
            }
        });
        rvChannels.setAdapter(channelAdapter);
        channelAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                if (position < 0 || position >= channelAdapter.getData().size()) return;
                ChannelEntry entry = channelAdapter.getData().get(position);
                onChannelClicked(entry);
            }
        });

        tvOverview.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (TextUtils.isEmpty(meta.overview)) return;
                DescDialog dialog = new DescDialog(mContext);
                dialog.setDescribe(meta.overview);
                dialog.show();
            }
        });
        // 中等 #9：季简介截断 maxLines=4，点击弹 DescDialog 显示完整季简介
        if (tvSeasonOverview != null) {
            tvSeasonOverview.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    TmdbSeasonBrief brief = findSeason(seasons, displaySeason);
                    if (brief == null || TextUtils.isEmpty(brief.overview)) return;
                    DescDialog dialog = new DescDialog(mContext);
                    dialog.setDescribe(brief.overview);
                    dialog.show();
                }
            });
        }
        if (tvViewAllSeasons != null) {
            tvViewAllSeasons.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    FastClickCheckUtil.check(v);
                    openSeasonCredits();
                }
            });
        }
    }

    private void openSeasonCredits() {
        if (destroyed || isFinishing() || seasons.isEmpty()) return;
        Intent intent = new Intent(mContext, SeasonCreditsActivity.class);
        intent.putExtra(SeasonCreditsActivity.EXTRA_SEASONS, seasons);
        intent.putExtra(SeasonCreditsActivity.EXTRA_TITLE,
                meta == null ? "" : safe(meta.title));
        startActivityForResult(intent, REQ_SEASONS);
    }

    private void readExtras() {
        Intent intent = getIntent();
        Bundle b = intent == null ? null : intent.getExtras();
        meta = new WorkMeta();
        seedPosterPic = "";
        seasons = new ArrayList<>();
        displaySeason = 0;
        guideSeason = 0;
        if (b == null) return;
        meta.pinId = b.getLong(WorkEntry.WD_PIN_ID, 0L);
        meta.tmdbId = b.getLong(WorkEntry.WD_TMDB_ID, 0L);
        meta.title = safe(b.getString(WorkEntry.WD_TITLE, ""));
        meta.titleOrig = safe(b.getString(WorkEntry.WD_TITLE_ORIG, ""));
        meta.year = b.getInt(WorkEntry.WD_YEAR, 0);
        // v3.1.30：海报统一归一 w500 并同步 posterHd；横图 backdrop 单独保存，仅无海报时兜底
        meta.poster = PosterResolver.normalizePath(safe(b.getString(WorkEntry.WD_POSTER, "")));
        meta.posterHd = meta.poster;
        meta.backdrop = PosterResolver.normalizePath(safe(b.getString(WorkEntry.WD_BACKDROP, "")));
        meta.workType = safe(b.getString(WorkEntry.WD_WORK_TYPE, ""));
        // v3.1.25：身份命名空间（movie/tv），与 wd_tmdb_id 一起贯通到 MetaResolver
        meta.mediaType = safe(b.getString(WorkEntry.WD_MEDIA_TYPE, ""));
        // v3.1.19：带季搜索带入的季信息（标题带季、季简介、季播出年、季海报已在 WD_TITLE/WD_OVERVIEW 等）
        meta.season = b.getInt(WorkEntry.WD_SEASON, 0);
        meta.seasonTitle = safe(b.getString(WorkEntry.WD_SEASON_TITLE, ""));
        // 带季入口优先入口季；普通入口待 TMDB seasons[] 到达后定最新已播季
        displaySeason = meta.season;
        guideSeason = meta.season;
        // 中等 #7：进程回收后 getIntent() 仍是原 Intent，读回选季结果写回的 seasons / displaySeason / guideSeason
        if (b.containsKey(KEY_SEASONS)) {
            try {
                ArrayList<TmdbSeasonBrief> restored =
                        (ArrayList<TmdbSeasonBrief>) b.getSerializable(KEY_SEASONS);
                seasons = copySeasons(restored);
            } catch (Throwable ignored) {
            }
        }
        // 显示季与导向季统一为同一个当前季，杜绝「片名第4季 / 简介第1季 / 播放源第4季」分叉
        if (b.containsKey(KEY_DISPLAY_SEASON) || b.containsKey(KEY_GUIDE_SEASON)) {
            int restoredSeason = b.getInt(KEY_GUIDE_SEASON,
                    b.getInt(KEY_DISPLAY_SEASON, displaySeason));
            displaySeason = restoredSeason;
            guideSeason = restoredSeason;
        }
        String seasonOverview = safe(b.getString(WorkEntry.WD_OVERVIEW, ""));
        entryOverview = seasonOverview;
        // v3.1.29 A1：WD_OVERVIEW 现已对普通电影卡（搜索卡自带简介）同样赋值，
        // 带季时即季简介；仅写入非身份字段 overview。
        if (!TextUtils.isEmpty(seasonOverview)) meta.overview = seasonOverview;
        seedSourceKey = safe(b.getString(WorkEntry.WD_SEED_SOURCE_KEY, ""));
        seedVodId = safe(b.getString(WorkEntry.WD_SEED_VOD_ID, ""));
        seedVodName = meta.title;
        // seed 原接口字段（TMDB 不可用/失败时用它填同一布局）
        String seedTitle = meta.title;
        // v3.1.19 L5：带季条目（season>0）标题先定稿为带季标题，再初始化 seedVodName / seedTitle，
        // 避免右栏片源匹配拿无季节目名去搜
        if (meta.season > 0 && !TextUtils.isEmpty(meta.seasonTitle)) {
            meta.title = meta.seasonTitle;
            seedVodName = meta.title;
            seedTitle = meta.title;
        }
        String seedType = safe(b.getString(WorkEntry.WD_SEED_TYPE, ""));
        String seedArea = safe(b.getString(WorkEntry.WD_SEED_AREA, ""));
        String seedLang = safe(b.getString(WorkEntry.WD_SEED_LANG, ""));
        String seedActor = safe(b.getString(WorkEntry.WD_SEED_ACTOR, ""));
        String seedDirector = safe(b.getString(WorkEntry.WD_SEED_DIRECTOR, ""));
        String seedPic = safe(b.getString(WorkEntry.WD_SEED_PIC, ""));
        seedYear = b.getInt(WorkEntry.WD_SEED_YEAR, 0);

        if (meta.year <= 0 && seedYear > 0) meta.year = seedYear;
        // v3.1.30：源站 pic 保留为独立兜底，避免宽高比 >1.3 的横图顶替竖版海报
        if (TextUtils.isEmpty(meta.poster) && !seedPic.isEmpty()) seedPosterPic = seedPic;
        // v3.1.6：详情页简介仅使用 TMDB 简介（MetaResolver 用 TMDB overview/overviewEn 覆盖）；
        // 原接口 seed 的简介（seedDes）不再采用，属于脏数据。
        if (TextUtils.isEmpty(meta.workType) && !seedType.isEmpty()) meta.workType = mapSeedType(seedType);
        if (!meta.hasMediaType()) meta.mediaType = WorkMeta.mediaTypeOfWorkType(meta.workType);
        if (!TextUtils.isEmpty(seedDirector)) meta.directors = splitNames(seedDirector);
        if (!TextUtils.isEmpty(seedActor)) meta.cast = splitNames(seedActor);
        // 审查 I5/Q10：地区 / 语言放独立字段，不再塞进题材区（genres 只放真正的题材）
        meta.area = seedArea;
        meta.language = seedLang;
        meta.origin = WorkMeta.ORIGIN_LOCAL;
        if (TextUtils.isEmpty(meta.title)) meta.title = seedTitle;
        if (TextUtils.isEmpty(meta.title) && !TextUtils.isEmpty(seedVodName)) meta.title = seedVodName;
        applySeasonToMeta(activeSeason());
    }

    /**
     * v3.1.19：右栏片源匹配用标题。带季条目固定用 {@link WorkMeta#seasonTitle}
     * （MetaResolver 的节目级 TMDB 详情不得把它覆盖回无季节目名）。
     */
    private String matchTitle(WorkMeta m) {
        if (m == null) return "";
        if (m.season > 0 && !TextUtils.isEmpty(m.seasonTitle)) return m.seasonTitle;
        return TextUtils.isEmpty(m.title) ? m.titleOrig : m.title;
    }

    /**
     * 原接口 type → 片库频道枚举：统一委托 {@link PinText#channelFromType(String)}，保证单点维护。
     */
    static String mapSeedType(String seedType) {
        return PinText.channelFromType(seedType);
    }

    private static List<String> splitNames(String raw) {
        List<String> out = new ArrayList<>();
        if (TextUtils.isEmpty(raw)) return out;
        String[] parts = raw.split("[,，/、]");
        for (String p : parts) {
            if (p == null) continue;
            String name = p.trim();
            if (!name.isEmpty() && !out.contains(name)) out.add(name);
        }
        return out;
    }

    // ---------------- 左栏元数据 ----------------

    private void renderMeta(WorkMeta m) {
        if (m == null) return;
        tvTitle.setText(m.title);
        if (TextUtils.isEmpty(m.titleOrig) || PinText.norm(m.titleOrig).equals(PinText.norm(m.title))) {
            tvAltTitle.setVisibility(View.GONE);
        } else {
            tvAltTitle.setVisibility(View.VISIBLE);
            tvAltTitle.setText(m.titleOrig);
        }
        String metaLine = m.metaLine();
        tvMetaLine.setText(metaLine);
        tvMetaLine.setVisibility(TextUtils.isEmpty(metaLine) ? View.GONE : View.VISIBLE);

        // v3.1.9：TMDB 元数据异步返回前先显示加载占位，解析彻底结束且仍无简介时才显示「暂无简介」
        if (!TextUtils.isEmpty(m.overview)) {
            tvOverview.setText(m.overview);
        } else if (!metaResolveDone && TmdbClient.available()) {
            tvOverview.setText("简介加载中…");
        } else {
            tvOverview.setText("暂无简介");
        }

        // v3.1.23：演职员区（编剧 → 导演 → 主演），人名重建为可聚焦标签。
        // 重建会移除旧 View（连带焦点），所以先记住「当前聚焦的人名」，重建 + 重连焦点链后按人名还原焦点。
        String focusedPerson = focusedPersonName();
        creditRows.clear();
        bindPersonRow(llWriters, "编剧：", m.writerPersons, m.writers, 5);
        bindPersonRow(llDirectors, "导演：", m.directorPersons, m.directors, 5);
        bindPersonRow(llCast, "主演：", m.castPersons, m.cast, 8);
        applyCreditRowSpacing();
        renderSeasonSection();
        restorePersonFocus(focusedPerson);

        // v3.1.30：详情大图竖版 posterHd 优先（FIT_CENTER 不裁切），仅无 poster 时用 backdrop
        //（CENTER_CROP 满铺），再退源站 pic；ivBackdrop 是 16:9 横图槽，允许横图，不启用
        // 2:3 海报槽位的「拒绝宽图」校验，避免误杀合法横图；绝不空白/拉伸。
        PosterResolver.Result img = PosterResolver.resolveDetail(
                m.posterHd, m.poster, m.backdrop, seedPosterPic);
        String imageKey = (img.sourcePic ? "s|" : "p|") + img.scaleType.name() + "|" + img.url;
        if (!TextUtils.isEmpty(img.url)) {
            if (!imageKey.equals(lastImageUrl)) {
                lastImageUrl = imageKey;
                int w = backdropWidthPx();
                int h = Math.max(1, Math.round(w * 9f / 16f));
                if (img.scaleType == ImageView.ScaleType.CENTER_CROP) {
                    ImgUtil.load(img.url, ivBackdrop, AutoSizeUtils.mm2px(mContext, 10), w, h, m.title);
                } else {
                    ImgUtil.load(img.url, ivBackdrop, 0, w, h, m.title, img.scaleType);
                }
            }
        } else {
            lastImageUrl = "";
            ivBackdrop.setImageDrawable(ImgUtil.createTextDrawable(TextUtils.isEmpty(m.title) ? "TVBox" : m.title));
        }
    }

    /** 当前季简介区（TMDB 主页模式）：无季/电影时整块 GONE，不影响非剧集页。 */
    private void renderSeasonSection() {
        if (llSeasonInfo == null) return;
        TmdbSeasonBrief current = findSeason(seasons, displaySeason);
        if (current == null || displaySeason <= 0) {
            llSeasonInfo.setVisibility(View.GONE);
            linkFocusChain();
            return;
        }
        llSeasonInfo.setVisibility(View.VISIBLE);
        String title = current.displayTitle();
        if (!TextUtils.isEmpty(current.name)) title = title + " · " + current.name;
        tvSeasonTitle.setText(title);
        tvSeasonOverview.setText(TextUtils.isEmpty(current.overview) ? "暂无本季简介" : current.overview);
        linkFocusChain();
    }

    private static TmdbSeasonBrief findSeason(List<TmdbSeasonBrief> list, int no) {
        if (list == null || no <= 0) return null;
        for (TmdbSeasonBrief s : list) {
            if (s != null && s.season == no) return s;
        }
        return null;
    }

    /**
     * 默认最新已播季：season_number>0 && air_date<=今天 && episode_count>0 取数值最大季
     * （防「9」压「24」）；air_date 空或全未播时按季号兜底。
     */
    private static int latestAiredSeason(List<TmdbSeasonBrief> list) {
        if (list == null || list.isEmpty()) return 0;
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
        int best = 0;
        for (TmdbSeasonBrief s : list) {
            if (!TmdbSeasonBrief.aired(s) || s.episodeCount <= 0) continue;
            if (!TextUtils.isEmpty(s.airDate) && s.airDate.compareTo(today) > 0) continue;
            if (s.season > best) best = s.season;
        }
        if (best > 0) return best;
        for (TmdbSeasonBrief s : list) {
            if (s == null || s.season <= 0 || s.episodeCount <= 0) continue;
            if (s.season > best) best = s.season;
        }
        return best;
    }

    private static ArrayList<TmdbSeasonBrief> copySeasons(List<TmdbSeasonBrief> src) {
        ArrayList<TmdbSeasonBrief> out = new ArrayList<>();
        if (src == null) return out;
        for (TmdbSeasonBrief s : src) {
            if (s != null) out.add(s.copy());
        }
        return out;
    }

    /** 中等 #8：按 season 号 merge 补空字段（尤其 en-US 晚回包季简介），保留已选季。 */
    private static ArrayList<TmdbSeasonBrief> mergeSeasonBriefs(
            List<TmdbSeasonBrief> base, List<TmdbSeasonBrief> incoming) {
        ArrayList<TmdbSeasonBrief> out = copySeasons(base);
        if (incoming == null || incoming.isEmpty()) return out;
        HashMap<Integer, TmdbSeasonBrief> bySeason = new HashMap<Integer, TmdbSeasonBrief>();
        for (int i = 0; i < out.size(); i++) {
            TmdbSeasonBrief cur = out.get(i);
            if (cur != null) bySeason.put(Integer.valueOf(cur.season), cur);
        }
        for (TmdbSeasonBrief in : incoming) {
            if (in == null) continue;
            TmdbSeasonBrief cur = bySeason.get(Integer.valueOf(in.season));
            if (cur == null) {
                TmdbSeasonBrief added = in.copy();
                out.add(added);
                bySeason.put(Integer.valueOf(in.season), added);
                continue;
            }
            if (TextUtils.isEmpty(cur.overview) && !TextUtils.isEmpty(in.overview)) cur.overview = in.overview;
            if (TextUtils.isEmpty(cur.name) && !TextUtils.isEmpty(in.name)) cur.name = in.name;
            if (TextUtils.isEmpty(cur.airDate) && !TextUtils.isEmpty(in.airDate)) cur.airDate = in.airDate;
            if (cur.airYear <= 0 && in.airYear > 0) cur.airYear = in.airYear;
            if (TextUtils.isEmpty(cur.posterPath) && !TextUtils.isEmpty(in.posterPath)) cur.posterPath = in.posterPath;
            if (cur.episodeCount <= 0 && in.episodeCount > 0) cur.episodeCount = in.episodeCount;
        }
        return out;
    }

    /** 当前季唯一真相源：优先显示季，其次导向季，最后入口季。 */
    private int activeSeason() {
        if (displaySeason > 0) return displaySeason;
        if (guideSeason > 0) return guideSeason;
        return meta == null ? 0 : Math.max(0, meta.season);
    }

    /** 当前季软导向态：非电影且已确定季号（含带季入口），右栏播放源统一按当前季导向。 */
    private boolean isGuided() {
        return meta != null && !meta.isMovie() && activeSeason() > 0;
    }

    /** 节目基名（去掉「第N季」后缀），供导向分词与切季标题复用。 */
    private String seasonBaseTitle() {
        if (meta == null) return "";
        String[] candidates = {meta.seasonTitle, meta.title, meta.titleOrig};
        for (String c : candidates) {
            if (TextUtils.isEmpty(c)) continue;
            SeasonTitle.Parsed p = SeasonTitle.parseCandidate(c, true);
            String base = p == null ? "" : p.baseRaw;
            if (TextUtils.isEmpty(base)) base = c;
            if (!TextUtils.isEmpty(base)) return base.trim();
        }
        return "";
    }

    /** 把片名、信息行年份、节目级简介统一对齐到当前显示的季，保证「显示哪一季播放源就是那一季」。 */
    private void applySeasonToMeta(int season) {
        if (meta == null || season <= 0 || !isGuided()) return;
        TmdbSeasonBrief brief = findSeason(seasons, season);
        if (brief == null) return;
        String base = seasonBaseTitle();
        if (!TextUtils.isEmpty(base)) {
            String seasonTitleText = base + " 第" + season + "季";
            meta.seasonTitle = seasonTitleText;
            meta.title = seasonTitleText;
        }
        if (brief.airYear > 0) meta.year = brief.airYear;
        if (!TextUtils.isEmpty(brief.overview)) {
            meta.overview = brief.overview;
            entryOverview = brief.overview;
        }
    }

    /** v3.1.21-FIX：首个可见演职员行距上方 10dp，其余可见行统一 6dp。 */
    private void applyCreditRowSpacing() {
        LinearLayout[] rows = {llWriters, llDirectors, llCast};
        int firstGap = getResources().getDimensionPixelSize(R.dimen.vs_10);
        int nextGap = getResources().getDimensionPixelSize(R.dimen.vs_6);
        boolean seenVisible = false;
        for (LinearLayout row : rows) {
            if (row == null || row.getVisibility() != View.VISIBLE) continue;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.getLayoutParams();
            if (lp != null) {
                lp.topMargin = seenVisible ? nextGap : firstGap;
                row.setLayoutParams(lp);
            }
            seenVisible = true;
        }
    }

    // ---------------- v3.1.17：演职员（编剧 / 导演 / 主演）可聚焦人名标签 ----------------

    /**
     * 渲染一个角色行：清空容器后重建「角色标签（不可聚焦）+ 每人一个可聚焦人名标签」。
     *
     * <p>refs（带 TMDB id）优先，为空退化纯姓名列表（id=0，点击走 TMDB 反查）；两者都空 → 整行 GONE。
     * 人名较多时按左栏可用宽度自动折行（每个折行是容器内的一个横向 LinearLayout），
     * 折行结果按 编剧 → 导演 → 主演 的先后顺序记录到 {@link #creditRows}，
     * 由 {@link #linkFocusChain()} 据此建立遥控器焦点链。</p>
     */
    private void bindPersonRow(LinearLayout row, String label, List<TmdbPersonRef> refs,
                               List<String> names, int max) {
        if (row == null) return;
        row.removeAllViews();
        final List<TmdbPersonRef> list = collectPersons(refs, names, max);
        if (list.isEmpty()) {
            row.setVisibility(View.GONE);
            return;
        }
        row.setVisibility(View.VISIBLE);

        final int gap = getResources().getDimensionPixelSize(R.dimen.vs_5);
        final int avail = creditsAvailWidth();

        // 角色标签：不可聚焦，仅作前缀
        TextView labelView = new TextView(mContext);
        labelView.setText(label);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.ts_18));
        labelView.setTextColor(getResources().getColor(R.color.color_BBFFFFFF));
        labelView.setFocusable(false);
        labelView.setFocusableInTouchMode(false);
        labelView.setSingleLine(true);
        labelView.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int labelWidth = labelView.getMeasuredWidth();

        LinearLayout lineView = null;
        List<View> lineChips = null;
        int lineWidth = 0;
        for (int i = 0; i < list.size(); i++) {
            final TmdbPersonRef ref = list.get(i);
            // 首个人名限制在「首行扣掉角色标签后的剩余宽度」，避免「导演：xx」这行被撑破
            int maxChipWidth = i == 0
                    ? Math.max(avail - labelWidth - gap, avail / 4)
                    : avail;
            TextView chip = createPersonChip(ref, maxChipWidth, gap);
            chip.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int chipWidth = chip.getMeasuredWidth() + gap;

            if (lineView == null) {
                lineView = newCreditLine(row, gap);
                lineChips = new ArrayList<>();
                creditRows.add(lineChips);
                lineView.addView(labelView);
                lineWidth = labelWidth + gap;
            } else if (lineWidth + chipWidth > avail) {
                // 放不下 → 折到下一行（续行不再重复角色标签）
                lineView = newCreditLine(row, gap);
                lineChips = new ArrayList<>();
                creditRows.add(lineChips);
                lineWidth = 0;
            }
            lineView.addView(chip);
            lineChips.add(chip);
            lineWidth += chipWidth;
        }
    }

    /** 收集一行要展示的人名：refs 优先（带 TMDB id），为空退化 names（id=0）；空名跳过，按 max 截断。 */
    private static List<TmdbPersonRef> collectPersons(List<TmdbPersonRef> refs, List<String> names, int max) {
        List<TmdbPersonRef> list = new ArrayList<>();
        if (refs != null && !refs.isEmpty()) {
            for (TmdbPersonRef r : refs) {
                if (r == null || TextUtils.isEmpty(r.name)) continue;
                list.add(r);
                if (list.size() >= max) break;
            }
        }
        if (list.isEmpty() && names != null) {
            for (String n : names) {
                if (TextUtils.isEmpty(n)) continue;
                list.add(new TmdbPersonRef(0L, n, ""));
                if (list.size() >= max) break;
            }
        }
        return list;
    }

    /** 新建一个折行容器（横向、不可聚焦）并挂到角色容器上。 */
    private LinearLayout newCreditLine(LinearLayout parent, int gap) {
        LinearLayout line = new LinearLayout(mContext);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setFocusable(false);
        line.setFocusableInTouchMode(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (parent.getChildCount() > 0) lp.topMargin = gap;
        line.setLayoutParams(lp);
        parent.addView(line);
        return line;
    }

    /**
     * 生成一个人名标签：可聚焦 + 可点击（遥控器 OK / 鼠标点击都会触发 click）、单行省略。
     * 背景复用项目现有 {@code bg_pin_chip} 焦点态 selector（focused = 蓝底 + 主题色描边），
     * 文字色常态超链接蓝（color_1890FF）并带下划线、focused 转纯白；角色标签不加下划线/不变蓝。
     */
    private TextView createPersonChip(final TmdbPersonRef ref, int maxWidthPx, int gap) {
        TextView chip = new TextView(mContext);
        chip.setText(ref.name);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.ts_18));
        chip.setTextColor(personChipTextColors());
        chip.getPaint().setUnderlineText(true);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setMaxWidth(Math.max(maxWidthPx, 1));
        chip.setBackgroundResource(R.drawable.bg_pin_chip);
        int padH = getResources().getDimensionPixelSize(R.dimen.vs_10);
        int padV = getResources().getDimensionPixelSize(R.dimen.vs_2);
        chip.setPadding(padH, padV, padH, padV);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = gap;
        chip.setLayoutParams(lp);
        chip.setId(View.generateViewId());
        chip.setFocusable(true);
        chip.setFocusableInTouchMode(false);
        chip.setClickable(true);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onPersonLinkClick(ref);
            }
        });
        return chip;
    }

    /** 人名标签文字色：focused → 纯白，其它 → 网页常见超链接蓝 color_1890FF（与 bg_pin_chip 的 focused 底色配合）。 */
    private ColorStateList personChipTextColors() {
        if (personChipTextColors == null) {
            int focused = getResources().getColor(R.color.color_FFFFFF);
            int normal = getResources().getColor(R.color.color_1890FF);
            personChipTextColors = new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_focused}, new int[]{}},
                    new int[]{focused, normal});
        }
        return personChipTextColors;
    }

    /** 演职员区可用宽度：优先用已布局的左栏文本宽度，未布局时按左栏（42% 屏宽）扣内边距估算。 */
    private int creditsAvailWidth() {
        int w = tvOverview == null ? 0 : tvOverview.getWidth();
        if (w <= 0 && llDirectors != null) w = llDirectors.getWidth();
        if (w <= 0) w = backdropWidthPx();
        return Math.max(w, 1);
    }

    /**
     * v3.1.17 遥控器焦点链（每次演职员重建后都要重新调用）：
     * <ul>
     *   <li>行内：左/右相邻标签互连；行首 ← tvOverview，行尾 → rvChannels；</li>
     *   <li>跨行：上/下按列索引就近连接（i ↔ min(i, 相邻行标签数 - 1)，越界已 clamp）；</li>
     *   <li>首行 ↑ → tvOverview（tvOverview 仍可聚焦，OK 弹简介全文 DescDialog）；</li>
     *   <li>末行 ↓ → rvChannels（rvChannels 自身 focusable=true，右栏为空时也能下移）；</li>
     *   <li>tvOverview ↓ → 首行首个标签；rvChannels ← → 首行首个标签（从右栏向左的自然落点）；</li>
     *   <li>演职员区为空时锚点复位为 NO_ID，退化为系统几何查找。</li>
     * </ul>
     */
    private void linkFocusChain() {
        if (tvOverview != null) tvOverview.setNextFocusDownId(View.NO_ID);
        if (rvChannels != null) rvChannels.setNextFocusLeftId(View.NO_ID);
        // 中等 #9：季简介可聚焦/点击阅读全文，接入 tvOverview → 季简介 → 查看全部季 焦点链
        if (tvSeasonOverview != null) {
            tvSeasonOverview.setNextFocusUpId(R.id.tvOverview);
            tvSeasonOverview.setNextFocusDownId(R.id.tvViewAllSeasons);
            tvSeasonOverview.setNextFocusRightId(R.id.rvChannels);
        }
        if (tvViewAllSeasons != null) {
            tvViewAllSeasons.setNextFocusUpId(R.id.tvSeasonOverview);
            tvViewAllSeasons.setNextFocusDownId(View.NO_ID);
        }
        // v3.1.36：相似影片 GONE 时完全保持既有焦点链，不触碰 rvSimilar
        if (rvSimilar != null) {
            rvSimilar.setNextFocusUpId(View.NO_ID);
            rvSimilar.setNextFocusDownId(View.NO_ID);
            rvSimilar.setNextFocusLeftId(View.NO_ID);
            rvSimilar.setNextFocusRightId(View.NO_ID);
        }
        boolean similarVisible = llSimilar != null && llSimilar.getVisibility() == View.VISIBLE
                && rvSimilar != null && similarAdapter != null && !similarAdapter.getData().isEmpty();
        boolean seasonVisible = llSeasonInfo != null && llSeasonInfo.getVisibility() == View.VISIBLE
                && tvViewAllSeasons != null;
        if (tvOverview == null || rvChannels == null) return;
        if (creditRows.isEmpty()) {
            if (seasonVisible) {
                tvOverview.setNextFocusDownId(R.id.tvSeasonOverview);
                tvViewAllSeasons.setNextFocusDownId(similarVisible ? R.id.rvSimilar : R.id.rvChannels);
            }
            if (similarVisible) {
                // D-F3：无演职员标签时 tvOverview 下行直达相似影片，形成 tvOverview → rvSimilar → rvChannels 闭环
                if (!seasonVisible) tvOverview.setNextFocusDownId(R.id.rvSimilar);
                rvSimilar.setNextFocusUpId(seasonVisible ? R.id.tvViewAllSeasons : R.id.tvOverview);
                rvSimilar.setNextFocusDownId(R.id.rvChannels);
                rvSimilar.setNextFocusRightId(R.id.rvChannels);
            }
            return;
        }

        final int rows = creditRows.size();
        int lastDownId = similarVisible ? R.id.rvSimilar : R.id.rvChannels;
        int firstUpId = seasonVisible ? R.id.tvViewAllSeasons : R.id.tvOverview;
        for (int r = 0; r < rows; r++) {
            List<View> row = creditRows.get(r);
            if (row == null || row.isEmpty()) continue;
            List<View> up = r > 0 ? creditRows.get(r - 1) : null;
            List<View> down = r < rows - 1 ? creditRows.get(r + 1) : null;
            for (int i = 0; i < row.size(); i++) {
                View chip = row.get(i);
                chip.setNextFocusLeftId(i > 0 ? row.get(i - 1).getId() : R.id.tvOverview);
                chip.setNextFocusRightId(i < row.size() - 1 ? row.get(i + 1).getId() : R.id.rvChannels);
                if (up == null || up.isEmpty()) {
                    chip.setNextFocusUpId(firstUpId);
                } else {
                    chip.setNextFocusUpId(up.get(Math.min(i, up.size() - 1)).getId());
                }
                if (down == null || down.isEmpty()) {
                    // 末行 ↓：相似影片可见时指向 rvSimilar，否则保持原 rvChannels
                    chip.setNextFocusDownId(lastDownId);
                } else {
                    chip.setNextFocusDownId(down.get(Math.min(i, down.size() - 1)).getId());
                }
            }
        }
        // 锚点：首行首个标签（creditRows 只记录非空折行）
        View firstChip = firstCreditChip();
        if (firstChip != null) {
            tvOverview.setNextFocusDownId(seasonVisible ? R.id.tvSeasonOverview : firstChip.getId());
            if (seasonVisible) tvViewAllSeasons.setNextFocusDownId(firstChip.getId());
            rvChannels.setNextFocusLeftId(firstChip.getId());
        }
        if (similarVisible) {
            // 相似影片 ↑ → 末行人名标签；↓ / → → rvChannels
            List<View> lastRow = creditRows.get(rows - 1);
            if (lastRow != null && !lastRow.isEmpty()) {
                rvSimilar.setNextFocusUpId(lastRow.get(0).getId());
            } else {
                rvSimilar.setNextFocusUpId(firstUpId);
            }
            rvSimilar.setNextFocusDownId(R.id.rvChannels);
            rvSimilar.setNextFocusRightId(R.id.rvChannels);
        }
    }

    // ---------------- v3.1.17：演职员标签焦点保持 / 就近回落 ----------------

    /** 当前焦点若落在某个人名标签上，返回其人名；否则返回 ""（重建后据此还原焦点）。 */
    private String focusedPersonName() {
        for (int r = 0; r < creditRows.size(); r++) {
            List<View> row = creditRows.get(r);
            if (row == null) continue;
            for (int i = 0; i < row.size(); i++) {
                View chip = row.get(i);
                if (chip == null || !chip.isFocused()) continue;
                CharSequence text = chip instanceof TextView ? ((TextView) chip).getText() : null;
                return text == null ? "" : text.toString();
            }
        }
        return "";
    }

    /**
     * 演职员标签重建后还原焦点：
     * <ul>
     *   <li>原本聚焦在某个人名标签上 → 在新标签中找同名者还原（元数据细化后同名标签必然还在）；
     *       若该人已不在新列表中，则回落到 tvOverview（不把焦点丢到别人的人名标签上）；</li>
     *   <li>原本没聚焦在人名标签上 → 只在页面此刻完全无焦点时才回落到 tvOverview，不打断用户。</li>
     * </ul>
     */
    private void restorePersonFocus(String personName) {
        boolean overviewUsable = tvOverview != null && tvOverview.getWindowToken() != null
                && tvOverview.getVisibility() == View.VISIBLE;
        if (!TextUtils.isEmpty(personName)) {
            View target = findChipByName(personName);
            if (target != null && target.requestFocus()) return;
            if (overviewUsable) tvOverview.requestFocus();
            return;
        }
        if (overviewUsable && !currentFocusValid()) {
            tvOverview.requestFocus();
        }
    }

    /** 在演职员标签里按人名找 View（找不到返回 null）。 */
    private View findChipByName(String name) {
        if (TextUtils.isEmpty(name)) return null;
        for (int r = 0; r < creditRows.size(); r++) {
            List<View> row = creditRows.get(r);
            if (row == null) continue;
            for (int i = 0; i < row.size(); i++) {
                View chip = row.get(i);
                if (chip instanceof TextView && name.contentEquals(((TextView) chip).getText())) return chip;
            }
        }
        return null;
    }

    /** 演职员区首个（首行首个）人名标签；无标签返回 null。 */
    private View firstCreditChip() {
        for (int r = 0; r < creditRows.size(); r++) {
            List<View> row = creditRows.get(r);
            if (row != null && !row.isEmpty()) return row.get(0);
        }
        return null;
    }

    /**
     * 右栏按 ← 回左栏时的「就近」人名标签：与当前右栏焦点垂直中心最接近的 chip。
     *
     * <p>chip 位于左栏 ScrollView 的嵌套层级中，{@code getTop()} 是相对各自父容器的，
     * 与右栏列表项不在同一坐标空间，不能直接比较；这里统一用 {@code getLocationOnScreen}
     * 取屏幕坐标后再比垂直中心。若两侧都取不到有效坐标（尚未布局），退化为首行首个 chip。</p>
     */
    private View nearestCreditChip(View focused) {
        if (creditRows.isEmpty()) return null;
        boolean hasFocusY = false;
        int focusCenterY = 0;
        if (focused != null && focused.getHeight() > 0) {
            int[] focusLoc = new int[2];
            focused.getLocationOnScreen(focusLoc);
            focusCenterY = focusLoc[1] + focused.getHeight() / 2;
            hasFocusY = true;
        }
        View best = null;
        int bestDelta = Integer.MAX_VALUE;
        int[] chipLoc = new int[2];
        for (int r = 0; r < creditRows.size(); r++) {
            List<View> row = creditRows.get(r);
            if (row == null) continue;
            for (int i = 0; i < row.size(); i++) {
                View chip = row.get(i);
                if (chip == null || chip.getVisibility() != View.VISIBLE || chip.getHeight() <= 0) continue;
                if (!hasFocusY) continue;
                chip.getLocationOnScreen(chipLoc);
                int delta = Math.abs(chipLoc[1] + chip.getHeight() / 2 - focusCenterY);
                if (delta < bestDelta) {
                    bestDelta = delta;
                    best = chip;
                }
            }
        }
        return best != null ? best : firstCreditChip();
    }

    /** 点击编剧/导演/主演：有 TMDB id 直接进人物页；无 id（本地库/seed 姓名）走 TMDB 反查后打开。 */
    private void onPersonLinkClick(final TmdbPersonRef ref) {
        if (ref == null || destroyed || isFinishing()) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastPersonClickAt < 500L) return;
        lastPersonClickAt = now;
        if (ref.id > 0) {
            PersonEntry.open(mContext, ref.id, ref.name);
            return;
        }
        final String name = PinText.safe(ref.name);
        if (name.isEmpty()) return;
        if (!com.github.tvbox.osc.pin.tmdb.TmdbClient.available()) {
            Toast.makeText(mContext, "未配置 TMDB 凭据，无法查找该影人", Toast.LENGTH_SHORT).show();
            return;
        }
        // v3.1.17：并发保护只靠 seq（同一人可能同时出现在导演/主演两行，不能用「同名进行中」拦截）
        final int seq = ++personLookupSeq;
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                List<TmdbPerson.Item> out = null;
                PinException err = null;
                try {
                    out = TmdbPersonClient.searchPerson(name, 1);
                } catch (PinException pe) {
                    err = pe;
                } catch (Throwable th) {
                    err = new PinException("搜索失败，请稍后重试", false, 0);
                }
                final List<TmdbPerson.Item> result = out;
                final PinException error = err;
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || isFinishing() || seq != personLookupSeq) return;
                        TmdbPerson.Item picked = pickPersonByName(name, result);
                        if (picked != null) {
                            PersonEntry.open(mContext, picked.id, picked.pickName());
                            return;
                        }
                        // 审查 I3：请求成功但无匹配 → 未找到；请求异常按 PinException 映射中文文案
                        String tip = error == null
                                ? "未找到该影人：" + name
                                : personLookupErrorText(error);
                        Toast.makeText(mContext, tip, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    /** 审查 I3：无 id 影人反查异常文案（不输出英文原文/HTTP 码细节，未配置单独提示）。 */
    private static String personLookupErrorText(PinException e) {
        if (e == null) return "搜索失败，请稍后重试";
        if (!com.github.tvbox.osc.pin.tmdb.TmdbClient.available()) {
            return "未配置 TMDB 凭据，请在设置中填写";
        }
        int code = e.httpCode;
        if (code == 429) return "搜索过于频繁，请稍后重试";
        if (code >= 500) return "TMDB 服务异常，请稍后重试";
        if (code == 401 || code == 403) return "TMDB 凭据无效，请检查设置";
        if (e.retryable) return "网络异常，请检查网络后重试";
        return "搜索失败，请稍后重试";
    }

    /** 从 /search/person 结果挑最匹配项：归一化精确同名(0) → 包含(4)；无头像再 +2（有头像优先），同分人气降序。 */
    private static TmdbPerson.Item pickPersonByName(String name, List<TmdbPerson.Item> items) {
        if (items == null || items.isEmpty()) return null;
        String target = PinText.norm(name);
        if (target.isEmpty()) return null;
        TmdbPerson.Item best = null;
        int bestScore = Integer.MAX_VALUE;
        double bestPop = -1d;
        for (TmdbPerson.Item it : items) {
            if (it == null || it.id <= 0) continue;
            String zh = PinText.norm(it.name);
            String orig = PinText.norm(it.originalName);
            String en = PinText.norm(it.enName);
            int score;
            if (target.equals(zh) || target.equals(orig) || target.equals(en)) {
                score = 0;
            } else if ((!zh.isEmpty() && (zh.contains(target) || target.contains(zh)))
                    || (!orig.isEmpty() && (orig.contains(target) || target.contains(orig)))
                    || (!en.isEmpty() && (en.contains(target) || target.contains(en)))) {
                score = 4;
            } else {
                continue;
            }
            if (TextUtils.isEmpty(it.profilePath)) score += 2;
            if (best == null || score < bestScore || (score == bestScore && it.popularity > bestPop)) {
                best = it;
                bestScore = score;
                bestPop = it.popularity;
            }
        }
        return best;
    }

    /** 左栏（weight 42）图片区的实际可用宽度。 */
    private int backdropWidthPx() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int leftW = Math.round(screenW * 0.42f);
        int padding = AutoSizeUtils.mm2px(mContext, 40) + AutoSizeUtils.mm2px(mContext, 20);
        int w = leftW - padding;
        return w < 1 ? 1 : w;
    }

    /**
     * v3.1.28 / v3.1.29 A2 两级身份校验的第一级 —— HARD_CONFLICT 整包拒收：
     * {@code seed.tmdbId > 0} 时，交付的元数据必须在 tmdbId 与（已知）mediaType 上与 seed 一致。
     * <p>任一不符即整包拒收（简介/海报/演职员/年份均不取），防止 2007 内容串进 1999 页面；
     * 年份漂移不在此级拒收，改由 {@link #reconcileMeta} 走非身份字段安全降级。</p>
     */
    private static boolean identityTrusted(WorkMeta seed, WorkMeta resolved) {
        if (seed == null || resolved == null) return false;
        if (seed.tmdbId <= 0) return true;
        if (resolved.tmdbId != seed.tmdbId) return false;
        String seedType = seed.mediaType;
        if (("movie".equals(seedType) || "tv".equals(seedType))
                && !seedType.equals(resolved.mediaType)) {
            return false;
        }
        return true;
    }

    /** v3.1.29 A2 第二级 —— YEAR_DRIFT：同 tmdbId + 同 mediaType，仅权威年份漂移 &gt;1。 */
    private static boolean yearDrift(WorkMeta seed, WorkMeta resolved) {
        return seed != null && resolved != null && seed.tmdbId > 0
                && seed.year > 0 && resolved.year > 0
                && Math.abs((long) resolved.year - (long) seed.year) > 1;
    }

    /**
     * v3.1.29 A2：YEAR_DRIFT 下仅合并非身份内容，所有身份字段一律保持 seed。
     * <p><b>绝不写入</b> title / titleOrig / year / poster / posterHd / tmdbId / mediaType / season / workType，
     * origin 保持 seed 的 {@link WorkMeta#ORIGIN_LOCAL}；因此身份未变，不触发假重匹配。</p>
     * 可合并：overview、directors / cast / writers 及 PersonRefs、genres、voteAvg、backdrop、countries。
     */
    private WorkMeta mergeTrustedContent(WorkMeta seed, WorkMeta resolved) {
        WorkMeta out = seed.copy();
        out.origin = WorkMeta.ORIGIN_LOCAL;
        // 搜索卡简介优先；seed/resolved 简介仅在其为空时补齐
        if (TextUtils.isEmpty(out.overview) && !TextUtils.isEmpty(entryOverview)) {
            out.overview = entryOverview;
        }
        if (TextUtils.isEmpty(out.overview) && !TextUtils.isEmpty(resolved.overview)) {
            out.overview = resolved.overview;
        }
        // v3.1.29 M2：题材/评分仅采信 TMDB 来源，防止本地库 tmdb_id 脏映射的题材/评分混入
        if (resolved.origin == WorkMeta.ORIGIN_TMDB) {
            if (resolved.genres != null && !resolved.genres.isEmpty()) {
                out.genres = new ArrayList<>(resolved.genres);
            }
        }
        if (resolved.countries != null && !resolved.countries.isEmpty()) {
            out.countries = new ArrayList<>(resolved.countries);
        }
        if (!TextUtils.isEmpty(resolved.backdrop)) out.backdrop = resolved.backdrop;
        // v3.1.29 L3：非身份字段 runtime 一并合并
        if (resolved.runtime > 0) out.runtime = resolved.runtime;
        if (resolved.directors != null && !resolved.directors.isEmpty()) {
            out.directors = new ArrayList<>(resolved.directors);
        }
        if (resolved.cast != null && !resolved.cast.isEmpty()) {
            out.cast = new ArrayList<>(resolved.cast);
        }
        if (resolved.writers != null && !resolved.writers.isEmpty()) {
            out.writers = new ArrayList<>(resolved.writers);
        }
        if (resolved.directorPersons != null && !resolved.directorPersons.isEmpty()) {
            out.directorPersons = new ArrayList<>(resolved.directorPersons);
        }
        if (resolved.castPersons != null && !resolved.castPersons.isEmpty()) {
            out.castPersons = new ArrayList<>(resolved.castPersons);
        }
        if (resolved.writerPersons != null && !resolved.writerPersons.isEmpty()) {
            out.writerPersons = new ArrayList<>(resolved.writerPersons);
        }
        // v3.1.29 M2：评分同样仅采信 TMDB 来源
        if (resolved.origin == WorkMeta.ORIGIN_TMDB && resolved.score > 0) {
            out.score = resolved.score;
            out.scoreLabel = TextUtils.isEmpty(resolved.scoreLabel)
                    ? "TMDB 评分" : resolved.scoreLabel;
        }
        out.tmdbRefined = false;
        return out;
    }

    /**
     * v3.1.29 A2：统一对 MetaResolver 交付结果做两级复核。
     *
     * @return {@code null} = HARD_CONFLICT 整包拒收；否则返回可直接渲染的元数据
     *         （YEAR_DRIFT → 非身份安全降级；身份一致 → 原样采用并补搜索卡简介保底）。
     */
    private WorkMeta reconcileMeta(WorkMeta seed, WorkMeta resolved) {
        if (!identityTrusted(seed, resolved)) return null;
        if (yearDrift(seed, resolved)) return mergeTrustedContent(seed, resolved);
        WorkMeta out = resolved.copy();
        // v3.1.29 L2：搜索卡简介无条件优先（带季时 entryOverview 即季简介，与带季口径一致无回归）
        if (!TextUtils.isEmpty(entryOverview)) out.overview = entryOverview;
        return out;
    }

    private void startMetaResolve() {
        final long pinId = meta.pinId;
        final String title = meta.title;
        final int year = meta.year;
        final String workType = meta.workType;
        final WorkMeta seed = meta.copy();
        seed.pinId = pinId;
        seed.title = title;
        seed.year = year;
        seed.workType = workType;
        MetaResolver.resolve(seed, new MetaResolver.Callback() {
            @Override
            public void onMeta(WorkMeta resolved) {
                if (destroyed || isFinishing() || resolved == null) return;
                // v3.1.29 A2：HARD_CONFLICT 整包拒收；YEAR_DRIFT 仅合并非身份内容（身份保持 seed）
                WorkMeta reconciled = reconcileMeta(seed, resolved);
                if (reconciled == null) return;
                // H1：reconcileMeta 用 resolved.copy() 时可能丢失带季字段，强制重放
                if (seed.season > 0) {
                    reconciled.season = seed.season;
                    reconciled.seasonTitle = seed.seasonTitle;
                }
                meta = reconciled;
                // 中等 #8：晚回包（en-US 补齐季简介）按 season 号 merge 补空，不整体替换已选季
                meta.seasons = mergeSeasonBriefs(seasons, resolved.seasons);
                if (!meta.seasons.isEmpty()) {
                    seasons = copySeasons(meta.seasons);
                    if (!meta.isMovie() && displaySeason <= 0) {
                        displaySeason = latestAiredSeason(seasons);
                        guideSeason = displaySeason;
                    }
                    guideSeason = displaySeason > 0 ? displaySeason : guideSeason;
                }
                applySeasonToMeta(activeSeason());
                renderMeta(meta);
                // v3.1.36：reconcileMeta 通过后，身份若就绪则发一次相似影片请求（去重）
                requestSimilarIfNeeded();
                // 审查 I1：元数据给出更准确的片名时（含初始标题为空的情况），
                // 只要右栏还只有 seed 条目就用新片名再匹配一次
                // v3.1.19：带季条目比较/匹配都用带季标题（matchTitle）
                // v3.1.26：身份（tmdbId/mediaType）或年份变化时无条件重启右栏匹配，避免左栏 1960、右栏按 2001 搜
                // v3.1.29：用 reconciled（YEAR_DRIFT 时身份等同 seed）判定，避免假重匹配
                // P0 #3：首次进入导向态 / 切季时 guideSeason 变化，也必须触发导向态重匹配
                String newTitle = matchTitle(meta);
                boolean identityChanged = meta.tmdbId != lastMatchedTmdbId
                        || !safe(meta.mediaType).equals(safe(lastMatchedMediaType))
                        || meta.year != lastMatchedYear
                        || meta.season != lastMatchedSeason;
                boolean guideChanged = isGuided() && guideSeason != lastMatchedGuideSeason;
                boolean titleChanged = !TextUtils.isEmpty(newTitle)
                        && !PinText.norm(newTitle).equals(PinText.norm(matchedTitle));
                if (identityChanged || guideChanged) {
                    clearNonSeedChannels(isGuided());
                    resolveBindingsThenMatch();
                } else if (titleChanged && !hasNonSeedChannel()) {
                    resolveBindingsThenMatch();
                }
            }
        }, new MetaResolver.Done() {
            @Override
            public void onDone() {
                if (destroyed || isFinishing()) return;
                metaResolveDone = true;
                // 解析结束仍无简介 → 由「简介加载中…」切换为「暂无简介」
                renderMeta(meta);
            }
        });
    }

    // ---------------- v3.1.36：相似影片（后端预计算 Top10，端上零计算零筛选） ----------------

    /**
     * 身份就绪即查询一次后端相似表；{@code signedId = movie ? tmdbId : -tmdbId}。
     * 用 {@link #similarRequested} / {@link #lastSimilarIdentity} 去重，身份变化或 onDestroy 时
     * {@code ++similarGeneration} 作废在途回调。
     */
    private void requestSimilarIfNeeded() {
        if (destroyed || isFinishing() || meta == null
                || meta.tmdbId <= 0 || !meta.hasMediaType()) return;
        final long signedId = "movie".equals(meta.mediaType) ? meta.tmdbId : -meta.tmdbId;
        final String identity = signedId + "|" + SimilarEndpoints.LANG;
        if (similarRequested && identity.equals(lastSimilarIdentity)) return;

        ++similarGeneration;
        // v3.1.36 审查 L3：作废在途相似请求与主线程投递，避免销毁/换身份后仍持有 Callback
        SimilarRepository.cancel();
        hideSimilarSection();
        similarRequested = true;
        lastSimilarIdentity = identity;
        final int gen = similarGeneration;
        SimilarRepository.load(signedId, SimilarEndpoints.LANG, new SimilarRepository.Callback() {
            @Override
            public void onResult(List<SimilarCard> cards, boolean ready) {
                if (destroyed || isFinishing() || gen != similarGeneration) return;
                if (!ready || cards == null || cards.isEmpty()) {
                    // 404 / ready:false / 断网 / 非 JSON / 空列表：纯隐藏，无 Toast/错误框/空态占高
                    hideSimilarSection();
                    return;
                }
                if (rvSimilar == null || llSimilar == null || similarAdapter == null) return;
                // 异步回包只 setNewData + rememberAnchor + restoreAnchor，绝不 requestFocus
                View focused = rvSimilar.findFocus();
                int pos = focused != null ? FocusAnchor.positionOf(rvSimilar, focused)
                        : (rvSimilar instanceof TvRecyclerView
                        ? ((TvRecyclerView) rvSimilar).getSelectedPosition() : -1);
                String key = pos >= 0 && pos < similarAdapter.getData().size()
                        ? similarAdapter.getData().get(pos).anchorKey() : null;
                FocusCoordinator.rememberAnchor(rvSimilar, pos, key, rvSimilar.hasFocus());
                similarAdapter.setNewData(cards);
                llSimilar.setVisibility(View.VISIBLE);
                linkFocusChain();
                FocusCoordinator.restoreAnchor(rvSimilar);
            }
        });
    }

    /** 降级 / 身份变化：隐藏整块相似区（XML 默认 gone，不占高）并恢复既有焦点链。 */
    private void hideSimilarSection() {
        if (llSimilar != null && llSimilar.getVisibility() != View.GONE) {
            llSimilar.setVisibility(View.GONE);
        }
        if (similarAdapter != null && !similarAdapter.getData().isEmpty()) {
            similarAdapter.setNewData(new ArrayList<SimilarCard>());
        }
        linkFocusChain();
    }

    // ---------------- 右栏片源列表 ----------------

    /** v3.1.26：先查本机绑定表，命中且源仍可见则直连已绑定 vodId，否则走常规匹配。 */
    private void resolveBindingsThenMatch() {
        if (destroyed || isFinishing()) return;
        // H7：导向态跳过 version / binding 直连，统一走 SeasonGuide 三层分级
        if (isGuided()) {
            startChannelMatch(null);
            return;
        }
        final int gen = matchGeneration;
        final String key = PinBindingStore.identityKey(meta.mediaType, meta.tmdbId, meta.title, meta.year);
        final String seedKey = seedSourceKey;
        try {
            PinBindingStore.getVersion(key, new PinBindingStore.Callback<PinBindingStore.Version>() {
                @Override
                public void onResult(PinBindingStore.Version version) {
                    if (destroyed || isFinishing() || gen != matchGeneration) return;
                    if (version != null && version.valid() && !TextUtils.isEmpty(version.chosenSourceKey)) {
                        // v3.1.29 B3/S2/M3：版本锚直连前年份复核，chosenYear<=0 的脏锚同样不放行；
                        // 清锚只用 invalidateVersion，保留正确的 source_binding（源不可见分支保持原样）
                        boolean yearOk = meta == null || meta.year <= 0
                                || (version.chosenYear > 0
                                && Math.abs((long) version.chosenYear - (long) meta.year) <= 1);
                        if (!yearOk) {
                            try {
                                PinBindingStore.invalidateVersion(key);
                            } catch (Throwable ignored) {
                            }
                        } else {
                            // v3.1.26 S4：版本锚直连前校验源存在且未隐藏，不满足则清版本锚回落常规匹配
                            boolean sourceOk = false;
                            try {
                                sourceOk = ApiConfig.get().getSource(version.chosenSourceKey) != null
                                        && !SourceManager.isHidden(version.chosenSourceKey);
                            } catch (Throwable ignored) {
                            }
                            if (sourceOk) {
                                startChannelMatch(toBoundPick(version.chosenSourceKey, version.chosenVodId,
                                        version.chosenYear, ""));
                                return;
                            }
                            try {
                                PinBindingStore.invalidate(key, null);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    resolveSeedBindingThenMatch(key, seedKey, gen);
                }
            });
        } catch (Throwable th) {
            startChannelMatch(null);
        }
    }

    private void resolveSeedBindingThenMatch(final String key, final String seedKey, final int gen) {
        try {
            PinBindingStore.getBinding(key, seedKey, new PinBindingStore.Callback<PinBindingStore.Binding>() {
                @Override
                public void onResult(PinBindingStore.Binding binding) {
                    if (destroyed || isFinishing() || gen != matchGeneration) return;
                    if (binding != null && binding.valid()) {
                        startChannelMatch(toBoundPick(seedKey, binding.vodId,
                                binding.year, binding.vodName));
                    } else {
                        startChannelMatch(null);
                    }
                }
            });
        } catch (Throwable th) {
            startChannelMatch(null);
        }
    }

    private static PinChannelMatcher.BoundPick toBoundPick(String sourceKey, String vodId,
                                                            int year, String vodName) {
        PinChannelMatcher.BoundPick pick = new PinChannelMatcher.BoundPick();
        pick.sourceKey = sourceKey;
        pick.vodId = vodId;
        pick.year = year;
        pick.vodName = vodName == null ? "" : vodName;
        pick.bound = true;
        return pick;
    }

    private void clearNonSeedChannels() {
        clearNonSeedChannels(false);
    }

    /** P0 #5：includeSeed=true 时整表清空（导向态入口/切季用，杜绝初始节目级 seed 残留冒充准确季源）。 */
    private void clearNonSeedChannels(boolean includeSeed) {
        List<ChannelEntry> data = channelAdapter.getData();
        if (data == null || data.isEmpty()) return;
        // v3.1.27：异步重匹配前记锚点（sourceKey|vodId），重绑后按稳定 key 回焦
        View focused = rvChannels.findFocus();
        int pos = focused == null
                ? rvChannels.getSelectedPosition()
                : FocusAnchor.positionOf(rvChannels, focused);
        String key = null;
        if (pos >= 0 && pos < data.size()) {
            ChannelEntry anchorEntry = data.get(pos);
            if (anchorEntry != null) {
                key = safe(anchorEntry.sourceKey) + "|" + safe(anchorEntry.vodId);
            }
        }
        FocusCoordinator.rememberAnchor(rvChannels, pos, key, rvChannels.hasFocus());
        for (int i = data.size() - 1; i >= 0; i--) {
            ChannelEntry e = data.get(i);
            if (e != null && (!e.seed || includeSeed)) data.remove(i);
        }
        // v3.1.42：重匹配前取消上一轮在测会话（条目已不在列表里，结果会被丢弃）
        for (SourceHealthTester.Session s : healthSessions.values()) {
            if (s != null) s.cancel();
        }
        healthSessions.clear();
        // v3.1.40：新一轮条目的排序尚未执行
        resortedForMatch = false;
        if (rvChannels != null) rvChannels.removeCallbacks(resortRunnable);
        channelAdapter.notifyDataSetChanged();
        FocusCoordinator.restoreAnchor(rvChannels);
        // 中等 1（焦点安全）：整表清空含 seed 时旧 ViewHolder 销毁，焦点退到 rvChannels 容器；
        // 复位选中位为 0，避免 onDone 补焦后遥控器下键停在容器而非首项（FocusAnchor 判定不变）
        if (includeSeed && rvChannels != null) {
            rvChannels.setSelectedPosition(0);
        }
        updateChannelHeaderCount();
    }

    private void startChannelMatch() {
        startChannelMatch(null);
    }

    private void startChannelMatch(PinChannelMatcher.BoundPick boundPick) {
        if (destroyed) return;
        // 审查 S3：先取消旧会话，并用代际号隔离旧回调
        if (currentMatch != null) {
            currentMatch.cancel();
            currentMatch = null;
        }
        final int gen = ++matchGeneration;
        // v3.1.40：新一代匹配重置「本代已排序」标志并取消上一代遗留的延迟排序
        resortedForMatch = false;
        if (rvChannels != null) rvChannels.removeCallbacks(resortRunnable);
        // P0 #5：导向态整表清空（含初始节目级 seed），seedVisible/boundVisible 已就位，
        // 避免残留 seed 占 tier 0 或冒充当前季准确源；非导向态 seed 置顶语义不变
        if (isGuided()) clearNonSeedChannels(true);
        lastMatchedTmdbId = meta.tmdbId;
        lastMatchedMediaType = safe(meta.mediaType);
        lastMatchedYear = meta.year;
        lastMatchedSeason = meta.season;
        lastMatchedGuideSeason = guideSeason;
        // 当前季导向用节目基名（由 SeasonGuide 拼「基名 + 第N季」），非导向态沿用带季标题
        final boolean guided = isGuided();
        String title = guided ? seasonBaseTitle() : matchTitle(meta);
        if (TextUtils.isEmpty(title)) title = matchTitle(meta);
        matchedTitle = title;
        channelLoading = true;
        seedVodName = TextUtils.isEmpty(meta.title) ? seedVodName : meta.title;
        showChannelLoading(true);
        currentMatch = PinChannelMatcher.match(this, sourceViewModel, meta, seedSourceKey, seedVodId, seedVodName,
                seedYear, boundPick, guided ? activeSeason() : 0, new PinChannelMatcher.Callback() {
                    @Override
                    public void onChannel(ChannelEntry entry) {
                        if (gen != matchGeneration || destroyed || isFinishing() || entry == null) return;
                        addChannelEntry(entry);
                    }

                    @Override
                    public void onProgress(int matched, int total, boolean timedOut, boolean failed) {
                        if (gen != matchGeneration || destroyed || isFinishing()) return;
                        channelTotal = total;
                        // v3.1.26 M2：灰区并列时 matched 可大于频道数，按实际条目数展示避免失真
                        // v3.1.32：显示中条目数不含折叠行
                        tvChannelHeader.setText("播放源 · " + visibleChannelCount()
                                + " 条 · 共 " + total + " 个频道");
                    }

                    @Override
                    public void onDone(boolean timedOut, String failureReason) {
                        if (gen != matchGeneration || destroyed || isFinishing()) return;
                        currentMatch = null;
                        channelLoading = false;
                        showChannelLoading(false);
                        // R1：早退（无可见源/无片名）时无 onProgress，补写最终 header 防残留「正在检索」
                        tvChannelHeader.setText("播放源 · " + visibleChannelCount()
                                + " 条 · 共 " + channelTotal + " 个频道");
                        updateChannelEmpty(timedOut, failureReason);
                        // I4：仅当页面确实没有有效焦点时才补焦，绝不抢走左栏简介焦点
                        // 中等 1：清表后焦点可能退到 rvChannels 容器自身（currentFocusValid 为 true），
                        // 此时强制下探首项，保证遥控器下键直接进入首个片源条目
                        boolean containerFocused = rvChannels != null && rvChannels.findFocus() == rvChannels;
                        if (!currentFocusValid() || containerFocused) {
                            focusFirstChannel(containerFocused);
                        }
                        // v3.1.40：匹配结束后延迟 400ms 尝试一次空闲排序（健康检测未空闲则等 idle 回调）
                        scheduleResort(400L);
                    }
                });
        if (currentMatch == null) {
            // 无候选源/无片名：match() 已同步回调 onDone
            channelLoading = false;
        }
    }

    private boolean hasNonSeedChannel() {
        for (ChannelEntry e : channelAdapter.getData()) {
            if (e != null && !e.seed) return true;
        }
        return false;
    }

    /**
     * v3.1.43：条目「原样立即入列」（严格按频道管理显示源顺序、不阻塞列表与点击），
     * 不再做健康探测/测速；入列前带上作品身份锚点（片名/年份/类型/季号）供详情防错片校验。
     */
    private void addChannelEntry(ChannelEntry entry) {
        if (entry == null) return;
        if (meta != null) {
            entry.workTitle = safe(meta.title);
            entry.workYear = meta.year;
            entry.workType = TextUtils.isEmpty(meta.workType) ? safe(meta.mediaType) : meta.workType;
            entry.workSeason = isGuided()
                    ? (entry.guideTier == SeasonGuide.TIER_L1 ? activeSeason() : 0)
                    : Math.max(0, meta.season);
        }
        addChannelEntryInternal(entry);
        enqueueHealthCheck(entry, false);
    }

    private void addChannelEntryInternal(ChannelEntry entry) {
        if (entry == null) return;
        List<ChannelEntry> data = channelAdapter.getData();
        // seed 唯一置顶：已有 seed（无论 sourceKey 是否相同）一律原位替换 index 0，不重复插入
        if (entry.seed) {
            // v3.1.26 S3：绑定直连与 seed 同 (sourceKey, vodId) 时先移除非 seed 重复条目
            for (int i = data.size() - 1; i >= 0; i--) {
                ChannelEntry old = data.get(i);
                if (old != null && !old.seed
                        && TextUtils.equals(old.sourceKey, entry.sourceKey)
                        && TextUtils.equals(safe(old.vodId), safe(entry.vodId))) {
                    data.remove(i);
                    channelAdapter.notifyItemRemoved(i);
                }
            }
            int seedIdx = -1;
            for (int i = 0; i < data.size(); i++) {
                ChannelEntry old = data.get(i);
                if (old != null && old.seed) {
                    seedIdx = i;
                    break;
                }
            }
            if (seedIdx >= 0) {
                data.set(seedIdx, entry);
                channelAdapter.notifyItemChanged(seedIdx);
                updateChannelEmpty(false, null);
                return;
            }
            data.add(0, entry);
            channelAdapter.notifyItemInserted(0);
            updateChannelEmpty(false, null);
            if (!currentFocusValid()) focusFirstChannel();
            return;
        }
        // v3.1.25：按 (sourceKey, vodId) 去重——同源自名不同 id 允许并列，避免误合并成另一部作品。
        // 原位替换不移动、不抢焦、不动 header；seed 置顶逻辑见上方分支。
        for (int i = 0; i < data.size(); i++) {
            ChannelEntry old = data.get(i);
            if (old == null || old.seed) continue;
            if (TextUtils.equals(old.sourceKey, entry.sourceKey)
                    && TextUtils.equals(safe(old.vodId), safe(entry.vodId))) {
                data.set(i, entry);
                channelAdapter.notifyItemChanged(i);
                updateChannelEmpty(false, null);
                return;
            }
        }
        // v3.1.43：其余严格按频道管理显示源顺序稳定插入（seed 置顶，其它同档）
        LinkedHashMap<String, Integer> rank = new LinkedHashMap<>();
        List<SourceBean> visible = SourceManager.getVisibleSources();
        if (visible != null) {
            for (int i = 0; i < visible.size(); i++) {
                SourceBean b = visible.get(i);
                if (b != null && !TextUtils.isEmpty(b.getKey())) {
                    rank.put(b.getKey(), Integer.valueOf(i));
                }
            }
        }
        int newRank = sourceRank(rank, entry.sourceKey);
        int newTier = initialChannelTier(entry);
        int insertAt = data.size();
        int start = (!data.isEmpty() && data.get(0) != null && data.get(0).seed) ? 1 : 0;
        for (int i = start; i < data.size(); i++) {
            ChannelEntry old = data.get(i);
            int oldTier = initialChannelTier(old);
            if (oldTier > newTier) {
                insertAt = i;
                break;
            }
            int oldRank = old == null ? Integer.MAX_VALUE : sourceRank(rank, old.sourceKey);
            if (oldTier == newTier && oldRank > newRank) {
                insertAt = i;
                break;
            }
        }
        data.add(insertAt, entry);
        channelAdapter.notifyItemInserted(insertAt);
        updateChannelEmpty(false, null);
        // I4/I5：增量刷新不覆盖进度 header、不抢已有焦点
        if (!currentFocusValid()) focusFirstChannel();
    }

    /** 初始插入档位 —— seed 0 / L1 1 / L3 2；非导向态其余统一 1（按频道管理显示源顺序）。 */
    private int initialChannelTier(ChannelEntry entry) {
        if (entry == null) return 1;
        if (entry.seed) return 0;
        if (isGuided()) return entry.guideTier == SeasonGuide.TIER_L3 ? 2 : 1;
        return 1;
    }

    private static int sourceRank(LinkedHashMap<String, Integer> rank, String sourceKey) {
        if (rank == null || TextUtils.isEmpty(sourceKey)) return Integer.MAX_VALUE;
        Integer idx = rank.get(sourceKey);
        return idx == null ? Integer.MAX_VALUE : idx.intValue();
    }

    // ---------------- v3.1.32：片源健康检测（先测后入列 / 折叠 / 重测） ----------------

    /** 条目身份键：{@code sourceKey|vodId}（与 FocusAnchor / 绑定表同口径）。 */
    private static String channelKey(ChannelEntry entry) {
        if (entry == null) return "";
        return SourceHealthTester.entryKey(entry.sourceKey, entry.vodId);
    }

    /**
     * v3.1.43：片源健康探测与测速已停用（保留方法签名兼容调用点，以后有时间再恢复），
     * 不提交任何探测任务、不发任何网络请求、不产出任何健康状态。
     */
    private void enqueueHealthCheck(final ChannelEntry entry, boolean force) {
    }

    /**
     * v3.1.42：检测结果回注（主线程）——<b>只更新状态/原因/排序档，绝不移除或隐藏条目</b>。
     *
     * <p>无论 FAILED、UNVERIFIED、详情不符还是解析超时，条目始终留在可见列表，
     * 用户可随时点击试播；回注只做 {@code notifyItemChanged}，不增删行、不抢焦点。</p>
     */
    private void applyHealth(String key, SourceHealth h) {
        if (h == null || TextUtils.isEmpty(key) || destroyed) return;
        List<ChannelEntry> data = channelAdapter.getData();
        for (int i = 0; i < data.size(); i++) {
            ChannelEntry target = data.get(i);
            if (target == null || !key.equals(channelKey(target))) continue;
            target.playKind = h.playKind == null ? "" : h.playKind;
            target.speedTier = h.speedTier;
            target.healthState = h.state;
            target.healthReason = displayReason(h);
            target.demoted = false;
            // soft 详情提示 + 解析临时态提示共用一个 noteOrigin 备份槽，消失时恢复原备注
            String hint = (h.detailSoft == null ? "" : h.detailSoft.trim());
            if (!TextUtils.isEmpty(h.noteHint)) {
                if (!hint.isEmpty()) hint += " · ";
                hint += h.noteHint.trim();
            }
            applyDetailSoftNote(target, hint);
            channelAdapter.notifyItemChanged(i);
            return;
        }
    }

    /** 空闲重排前的焦点锚点（稳定 key = sourceKey|vodId）。 */
    private void rememberChannelAnchor() {
        List<ChannelEntry> data = channelAdapter.getData();
        if (data.isEmpty()) return;
        View focused = rvChannels.findFocus();
        int pos = focused == null
                ? rvChannels.getSelectedPosition()
                : FocusAnchor.positionOf(rvChannels, focused);
        String key = null;
        if (pos >= 0 && pos < data.size()) {
            ChannelEntry e = data.get(pos);
            if (e != null) key = channelKey(e);
        }
        FocusCoordinator.rememberAnchor(rvChannels, pos, key, rvChannels.hasFocus());
    }

    /** 仅刷新某条目的健康度渲染（不增删条目、不抢焦点）。 */
    private void refreshHealthRow(ChannelEntry entry) {
        if (entry == null) return;
        List<ChannelEntry> data = channelAdapter.getData();
        for (int i = 0; i < data.size(); i++) {
            if (data.get(i) == entry) {
                channelAdapter.notifyItemChanged(i);
                return;
            }
        }
    }

    // ---------------- v3.1.40：空闲排序（每代匹配只排一次） ----------------

    /** 是否还有健康检测排队/在测（在测会话表非空即视为未空闲）。 */
    private boolean healthBusy() {
        for (SourceHealthTester.Session s : healthSessions.values()) {
            if (s != null) return true;
        }
        return false;
    }

    /** 延迟触发一次空闲排序（多次调用只保留最后一次）。 */
    private void scheduleResort(long delayMs) {
        if (destroyed || isFinishing() || rvChannels == null) return;
        rvChannels.removeCallbacks(resortRunnable);
        rvChannels.postDelayed(resortRunnable, Math.max(0L, delayMs));
    }

    /**
     * v3.1.43：可见段（seed 之后全部条目）稳定重排一次——仅 seed 置顶，其余严格按
     * 频道管理显示源顺序（同档按 orderIdx 稳定），不打乱用户排序。
     *
     * <p>仅在匹配已结束时执行一次（{@link #resortedForMatch}），不与
     * {@link #addChannelEntryInternal} 的增量插入互相覆盖；<b>无折叠行、无条目移除</b>，
     * 排序后按 {@link FocusCoordinator} 锚点保焦，不抢焦点。</p>
     */
    private void resortChannelsOnce() {
        if (destroyed || isFinishing() || resortedForMatch) return;
        if (channelLoading || healthBusy()) return; // 等匹配与健康检测都空闲
        resortedForMatch = true;
        List<ChannelEntry> data = channelAdapter.getData();
        if (data == null || data.size() < 2) return;
        int start = (!data.isEmpty() && data.get(0) != null && data.get(0).seed) ? 1 : 0;
        int end = data.size();
        if (end - start <= 1) return;
        final List<ChannelEntry> seg = new ArrayList<ChannelEntry>(data.subList(start, end));
        final HashMap<ChannelEntry, Integer> orderIdx = new HashMap<ChannelEntry, Integer>();
        for (int i = 0; i < seg.size(); i++) orderIdx.put(seg.get(i), Integer.valueOf(i));
        java.util.Collections.sort(seg, new java.util.Comparator<ChannelEntry>() {
            @Override
            public int compare(ChannelEntry a, ChannelEntry b) {
                int ra = resortRank(a);
                int rb = resortRank(b);
                if (ra != rb) return ra - rb;
                Integer oa = orderIdx.get(a);
                Integer ob = orderIdx.get(b);
                return (oa == null ? 0 : oa.intValue()) - (ob == null ? 0 : ob.intValue());
            }
        });
        boolean moved = false;
        for (int i = 0; i < seg.size(); i++) {
            if (data.get(start + i) != seg.get(i)) {
                moved = true;
                break;
            }
        }
        if (!moved) return;
        rememberChannelAnchor();
        for (int i = 0; i < seg.size(); i++) data.set(start + i, seg.get(i));
        channelAdapter.notifyDataSetChanged();
        FocusCoordinator.restoreAnchor(rvChannels);
    }

    /** v3.1.43 + P0 #2：仅 seed 置顶(0)；导向态按 L1(1) → L3(2) 分区，同档按频道管理顺序稳定排列。 */
    private int resortRank(ChannelEntry e) {
        if (e == null) return 1;
        if (e.seed) return 0;
        if (isGuided()) return e.guideTier == SeasonGuide.TIER_L3 ? 2 : 1;
        return 1;
    }

    private void cancelHealth(ChannelEntry entry) {
        if (entry == null) return;
        SourceHealthTester.Session session = healthSessions.remove(channelKey(entry));
        if (session != null) session.cancel();
    }

    /** 单条重测（忽略 TTL 强制重算）。 */
    private void retestEntry(ChannelEntry entry) {
        if (entry == null || destroyed) return;
        enqueueHealthCheck(entry, true);
    }

    /** v3.1.43：长按 MENU 不再触发健康探测，仅提示用户自行调整频道顺序。 */
    private int retestAllFailed() {
        Toast.makeText(mContext, "片源检测已停用，可在频道管理中调整顺序", Toast.LENGTH_SHORT).show();
        return 0;
    }

    /** 注脚展示用原因：FAILED/UNVERIFIED 展示具体原因；OK 且非云盘直链展示测速档词；其余空。 */
    private String displayReason(SourceHealth h) {
        if (h == null) return "";
        if (h.state == SourceHealth.FAILED || h.state == SourceHealth.UNVERIFIED) {
            return h.reason == null ? "" : h.reason;
        }
        if (h.state == SourceHealth.OK && "direct".equals(h.playKind)) {
            return speedLabelOf(h.speedTier);
        }
        return "";
    }

    /**
     * v3.1.42：把详情二次校验 soft 提示与解析临时态提示写进既有 {@link ChannelEntry#note}
     * （仅提示、不隐藏、不影响健康状态/速度档/点击试播）。
     *
     * <p>借用 note 前先用 {@link ChannelEntry#noteOrigin} 备份原备注（如「带入片源」「已绑定」/
     * 源自带 note），重复写入保持备份不变；soft 消失时用备份恢复并清空备份，不丢失原备注。</p>
     */
    private static void applyDetailSoftNote(ChannelEntry target, String soft) {
        if (target == null) return;
        String s = soft == null ? "" : soft.trim();
        if (!TextUtils.isEmpty(s)) {
            if (target.noteOrigin == null) {
                target.noteOrigin = target.note == null ? "" : target.note;
            }
            target.note = s;
            return;
        }
        if (target.noteOrigin == null) return;
        target.note = target.noteOrigin;
        target.noteOrigin = null;
    }

    /** 测速档文案（快 / 中 / 慢 / 空），使用 strings 资源便于统一改文案。 */
    private String speedLabelOf(int tier) {
        switch (tier) {
            case SourceHealth.TIER_FAST:
                return getString(R.string.pin_health_speed_fast);
            case SourceHealth.TIER_MID:
                return getString(R.string.pin_health_speed_mid);
            case SourceHealth.TIER_SLOW:
                return getString(R.string.pin_health_speed_slow);
            default:
                return "";
        }
    }

    /** v3.1.42：全部匹配到的片源均为可见条目。 */
    private int visibleChannelCount() {
        int n = 0;
        for (ChannelEntry e : channelAdapter.getData()) {
            if (e != null) n++;
        }
        return n;
    }

    private void updateChannelHeaderCount() {
        if (tvChannelHeader == null) return;
        tvChannelHeader.setText("播放源 · " + visibleChannelCount()
                + " 条 · 共 " + channelTotal + " 个频道");
    }

    private void showChannelLoading(boolean show) {
        pbChannelLoading.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            // D-F2：隐藏空态前清焦点并销毁连击控制器，不留 GONE 且 focusable 的残留焦点
            if (tvChannelEmpty.hasFocus()) tvChannelEmpty.clearFocus();
            syncEmptyUnlock(false);
            // M2：加载态与空态文案互斥，避免「正在检索」与「未配置播放源」同时可见
            tvChannelEmpty.setVisibility(View.GONE);
            tvChannelHeader.setText("播放源 · 正在检索显示的频道…");
        }
    }

    /** 仅管理空态显隐与文案；进度 header 统一由 onProgress 驱动（I5）。 */
    private void updateChannelEmpty(boolean timedOut, String failureReason) {
        int count = channelAdapter.getData().size();
        if (count > 0 || channelLoading) {
            tvChannelEmpty.setVisibility(View.GONE);
            emptyNoSource = false;
            syncEmptyUnlock(false);
            return;
        }
        tvChannelEmpty.setVisibility(View.VISIBLE);
        String tip;
        // 无源提示仅在列表确为空且未配置播放源时展示（不存在折叠区）
        boolean noPlaybackConfig = channelTotal <= 0
                && TextUtils.isEmpty(ApiConfig.get().getSpider());
        if (channelTotal <= 0) {
            tip = noPlaybackConfig
                    ? getString(R.string.own_no_source_tip)
                    : "尚无已启用的频道\n请先在「设置 - 频道管理」中启用数据源";
        } else if (TextUtils.isEmpty(matchedTitle)) {
            tip = "缺少影片名称，无法匹配播放源";
        } else if (timedOut) {
            tip = "部分频道响应超时，可返回后重试";
        } else if (!TextUtils.isEmpty(failureReason)) {
            tip = "部分频道" + failureReason + "，可返回后重试";
        } else if (isGuided()) {
            // v3.1.22-FIX：仅「全部频道正常完成且 0 命中」才断言「暂无此季」，绝不回退无季节目级条目
            tip = "暂无此季";
        } else {
            tip = "该影片在已启用频道中暂无播放源";
        }
        tvChannelEmpty.setText(tip);
        emptyNoSource = noPlaybackConfig;
        syncEmptyUnlock(noPlaybackConfig);
    }

    /**
     * R1 方案 A + D-F1：空态时连击控制器挂在 {@link #rvChannels} 容器（无子项，焦点自然落在容器），
     * {@code tvChannelEmpty} 恒不可聚焦，保留 rvChannels 的 nextFocusLeft 回左栏能力，杜绝焦点陷阱。
     * 隐藏配置机制已撤销：空态入口直接 openSettingFromEmpty()，并走鼠标两步确认
     *（首击移焦、再击进入设置页，含 fromDetail=true 返回后的配置失败重试）。
     * 非空态/加载态必须 destroy()，绝不拦截片源点击与 OK 键。
     */
    private void syncEmptyUnlock(boolean enabled) {
        if (tvChannelEmpty == null || rvChannels == null) return;
        tvChannelEmpty.setFocusable(false);
        tvChannelEmpty.setFocusableInTouchMode(false);
        tvChannelEmpty.setClickable(false);
        tvChannelEmpty.setOnClickListener(null);
        if (!enabled || destroyed || isFinishing()) {
            if (emptyUnlockController != null) {
                emptyUnlockController.destroy();
                emptyUnlockController = null;
            }
            // 无条件解除豁免：控制器销毁时必须清 tag，
            // 否则有片源条目后鼠标首击即绕过 FocusCoordinator 两步确认闸门
            FocusCoordinator.unregisterExempt(rvChannels);
            rvChannels.setOnClickListener(null);
            return;
        }
        if (emptyUnlockController != null) {
            emptyUnlockController.destroy();
            emptyUnlockController = null;
        }
        // 空态入口同样走 FocusCoordinator 两步确认闸门：rvChannels 自身 focusable，
        // 鼠标首击移焦并消费 UP，再击才执行 openSettingFromEmpty()，不豁免
        rvChannels.setOnClickListener(v -> openSettingFromEmpty());
    }

    private void openSettingFromEmpty() {
        if (destroyed || isFinishing()) return;
        Intent intent = new Intent(this, SettingActivity.class);
        intent.putExtra(SettingActivity.EXTRA_FROM_DETAIL, true);
        startActivity(intent);
    }

    /**
     * 右栏聚焦（审查 I10）：只在「当前焦点还没落在右栏列表项」且列表非空时聚焦首项；
     * 空态时不抢焦点，仅在页面没有焦点时把焦点交给左栏可聚焦的简介。
     */
    private void focusFirstChannel() {
        focusFirstChannel(false);
    }

    /** 中等 1：forceFromContainer=true 时允许从 rvChannels 容器自身焦点下探到首项，不触碰 FocusAnchor 基线。 */
    private void focusFirstChannel(boolean forceFromContainer) {
        if (destroyed || isFinishing()) return;
        if (channelAdapter.getData().isEmpty()) {
            if (currentFocusValid()) return;
            if (tvOverview != null && tvOverview.isFocusable() && tvOverview.getVisibility() == View.VISIBLE) {
                tvOverview.requestFocus();
            }
            return;
        }
        if (focusInChannelList() && (!forceFromContainer || rvChannels.findFocus() != rvChannels)) return;
        rvChannels.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing()) return;
                if (focusInChannelList() && (!forceFromContainer || rvChannels.findFocus() != rvChannels)) return;
                rvChannels.setSelectedPosition(0);
                View child = rvChannels.getChildAt(0);
                if (child != null) child.requestFocus();
                else rvChannels.requestFocus();
            }
        });
    }

    /** 当前首选项是否就在右栏列表（自身或其子项）。 */
    private boolean focusInChannelList() {
        View root = getWindow() == null ? null : getWindow().getDecorView();
        View focus = root == null ? null : root.findFocus();
        if (focus == null) return false;
        View cur = focus;
        while (cur != null) {
            if (cur == rvChannels) return true;
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return false;
    }

    /** 页面当前是否已有有效焦点（避免打断用户操作）。 */
    private boolean currentFocusValid() {
        View root = getWindow() == null ? null : getWindow().getDecorView();
        View focus = root == null ? null : root.findFocus();
        return focus != null && focus.isFocusable() && focus.getVisibility() == View.VISIBLE;
    }

    // ---------------- 点源 → 原版详情页 ----------------

    private void onChannelClicked(final ChannelEntry entry) {
        if (entry == null || destroyed || isFinishing()) return;
        // v3.1.42：任何健康状态（含 FAILED / UNVERIFIED）都直接进播放，只在检测中取消在测任务
        if (entry.healthState == SourceHealth.TESTING) {
            cancelHealth(entry);
            entry.demoted = false;
            entry.healthState = SourceHealth.PENDING;
            entry.healthReason = "";
            refreshHealthRow(entry);
        }
        SourceBean bean = ApiConfig.get().getSource(entry.sourceKey);
        if (bean == null) {
            Toast.makeText(mContext, "该数据源已失效", Toast.LENGTH_SHORT).show();
            return;
        }
        saveBindingFor(entry);
        playDirect(entry);
    }

    /** v3.1.26：用户点选即写入绑定；有权威 id 时额外写 work_version，带季不写版本锚。 */
    private void saveBindingFor(ChannelEntry entry) {
        try {
            // v3.1.26 M7：带季条目不写版本锚；H7：导向态也不写 work_version / binding，
            // 避免 L1 点选写入 chosenYear=2024 后下次因年差 33 invalidateVersion，而 source_binding 仍直连错季
            if (isGuided()) return;
            if (entry == null || TextUtils.isEmpty(entry.sourceKey) || TextUtils.isEmpty(entry.vodId)) return;
            // v3.1.29 B3：GRAY 条目不写版本锚、不写来源绑定，切断「2007 片源 → 已绑定直连」反馈环；
            // 用户点选仍照常进入原版详细页播放。
            if (entry.confidence == PinTitleMatch.CONF_GRAY) return;
            String key = PinBindingStore.identityKey(meta.mediaType, meta.tmdbId, meta.title, meta.year);
            // 候选年份未知时记 0，避免把身份年份伪标到未知版本上
            int year = entry.vodYear > 0 ? entry.vodYear : (entry.year > 0 ? entry.year : 0);
            // v3.1.26 S4：name: 键无权威 id，只写 source_binding，避免同名同年重拍共享版本锚
            if (!key.startsWith("name:")) {
                PinBindingStore.Version v = new PinBindingStore.Version();
                v.identityKey = key;
                v.mediaType = safe(meta.mediaType);
                v.tmdbId = meta.tmdbId;
                v.chosenYear = year;
                v.chosenVodId = entry.vodId;
                v.chosenSourceKey = entry.sourceKey;
                PinBindingStore.saveVersion(v);
            }
            PinBindingStore.Binding b = new PinBindingStore.Binding();
            b.identityKey = key;
            b.sourceKey = entry.sourceKey;
            b.vodId = entry.vodId;
            b.year = year;
            b.vodName = safe(entry.vodName);
            b.confidence = entry.confidence > 0 ? entry.confidence : PinTitleMatch.CONF_HIGH;
            PinBindingStore.saveBinding(b);
        } catch (Throwable ignored) {
        }
    }

    /**
     * v3.1.17：点击任意片源（电影/剧集/综艺/动画/类型未知一律相同）进入原版 {@code DetailActivity}：
     * 左上小窗预览跟随 {@code SHOW_PREVIEW}（默认开）、右上影片信息简介、下方线路 tab 与选集网格，
     * 由用户选线路/选集后再全屏起播；本页不再自动全屏起播（不再传 EXTRA_AUTO_PLAY /
     * EXTRA_AUTO_PLAY_FLAG / EXTRA_AUTO_PLAY_INDEX / EXTRA_FROM_WORK_DETAIL）。
     *
     * <p>v3.1.19：追加 {@code EXTRA_STAY_DETAIL=true}——原版详细页<b>不得自动播放任何一集</b>
     * （不创建 PlayFragment、不自动起播、不进全屏，小窗保持静态占位，初始焦点落选集网格）。</p>
     * <p>v3.1.40：回归旧版小窗直出播放，不再传 {@code EXTRA_STAY_DETAIL}（该标记已只读忽略）。</p>
     */
    private void playDirect(ChannelEntry entry) {
        lastPlayedSourceKey = entry.sourceKey == null ? "" : entry.sourceKey;
        lastPlayedVodId = entry.vodId == null ? "" : entry.vodId;
        Intent intent = new Intent(mContext, DetailActivity.class);
        intent.putExtra("id", entry.vodId);
        intent.putExtra("sourceKey", entry.sourceKey);
        intent.putExtra("title", TextUtils.isEmpty(meta.title) ? entry.vodName : meta.title);
        intent.putExtra("picture", TextUtils.isEmpty(meta.poster) ? entry.pic : meta.poster);
        // v3.1.21：把已匹配到的 TMDB id / 年份 / 季号透传给详细页，作为跨片源续播键锚点
        // v3.1.26：若用户点选的候选年份与简介页身份年份明显冲突，不贴 A 的 canonTmdbId 到 B
        // v3.1.26 S6：仅在身份已锁定权威 id 时才因年份冲突清零 canon，避免源站错标年份中断续播
        // v3.1.29 B3：源站 vodYear<=0 时追加片名年份冲突判定，防止「完美无瑕2007」与 1999 共享进度键
        // H5：导向态不得因季播出年（如 1991 节目的 2024 S24）清零 canonTmdbId，防止进度键分裂
        boolean guided = isGuided();
        boolean yearConflict = false;
        if (!guided && meta != null && meta.tmdbId > 0 && meta.year > 0) {
            boolean vodYearConflict = entry.vodYear > 0
                    && Math.abs((long) entry.vodYear - (long) meta.year) > 1;
            boolean vodNameYearConflict = false;
            if (!vodYearConflict && entry.vodYear <= 0 && !TextUtils.isEmpty(entry.vodName)) {
                int nameYear = PinTitleMatch.versionYearInName(entry.vodName);
                vodNameYearConflict = nameYear > 0
                        && Math.abs((long) nameYear - (long) meta.year) > 1;
            }
            yearConflict = vodYearConflict || vodNameYearConflict;
        }
        long canonId = yearConflict || meta == null ? 0L : meta.tmdbId;
        int canonYear = yearConflict ? Math.max(0, entry.vodYear) : (meta == null ? 0 : meta.year);
        // 续播季锚点统一用当前显示季；L3 兜底源不再误贴入口旧季
        int canonSeason = activeSeason();
        intent.putExtra(DetailActivity.EXTRA_CANON_TMDB_ID, canonId);
        intent.putExtra(DetailActivity.EXTRA_CANON_YEAR, canonYear);
        intent.putExtra(DetailActivity.EXTRA_CANON_SEASON, canonSeason);
        intent.putExtra(DetailActivity.EXTRA_CANON_MEDIA_TYPE, meta == null ? "" : meta.mediaType);
        startActivity(intent);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        // v3.1.36：作废在途相似影片回包，并解除主线程 Message 对 Callback→Activity 的强引用
        similarGeneration++;
        SimilarRepository.cancel();
        // v3.1.4：屏蔽在途人物反查回调
        personLookupSeq++;
        // 审查 S3：取消正在进行的频道匹配，注销观察者并清理超时
        if (currentMatch != null) {
            currentMatch.cancel();
            currentMatch = null;
        }
        matchGeneration++;
        // v3.1.40：取消延迟排序任务，避免销毁后回调
        if (rvChannels != null) rvChannels.removeCallbacks(resortRunnable);
        // v3.1.32：取消在测的片源健康检测并注销 health 旁路观察者
        if (healthTester != null) {
            healthTester.setIdleCallback(null);
            healthTester.cancel();
            healthTester = null;
        }
        healthSessions.clear();
        configAppliedPending = false;
        pageResumed = false;
        syncEmptyUnlock(false);
        if (EventBus.getDefault().isRegistered(this)) {
            EventBus.getDefault().unregister(this);
        }
        super.onDestroy();
    }

    /**
     * v3.1.17：右栏列表按 ← 回左栏（兜底）；v3.1.36：相似影片卡片按 → 回右栏 rvChannels（兜底）。
     * RecyclerView 在自身内部做焦点查找时不会沿用到父级（rvChannels / rvSimilar）的
     * nextFocus*Id，故这里补一层：
     * <ul>
     *   <li>仅 ACTION_DOWN 且 {@code repeatCount == 0}（避免长按连发反复抢焦点）；</li>
     *   <li>← 仅当焦点确实落在右栏列表时生效；目标取「就近」人名标签
     *       （与当前右栏焦点垂直中心最接近者，见 {@link #nearestCreditChip(View)}）；</li>
     *   <li>→ 仅当相似区 VISIBLE 且焦点落在 rvSimilar（自身或子卡片）时生效；
     *       llSimilar GONE 时完全不介入既有焦点链；</li>
     *   <li>只有 requestFocus 成功才消费事件，否则交回系统默认处理。</li>
     * </ul>
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT
                && focusInChannelList()) {
            View target = nearestCreditChip(currentFocusView());
            if (target != null && target.requestFocus()) return true;
        }
        // v3.1.36：相似卡片按 RIGHT → 右栏 rvChannels（子项不沿用父级 nextFocusRightId）
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                && llSimilar != null && llSimilar.getVisibility() == View.VISIBLE
                // ViewGroup.hasFocus() 已含子项焦点；再并 findFocus() 做防御，确保子卡片持焦时必命中
                && rvSimilar != null && (rvSimilar.hasFocus() || rvSimilar.findFocus() != null)
                && rvChannels != null && rvChannels.requestFocus()) {
            return true;
        }
        // D-F3：相似卡片按 DOWN → 右栏 rvChannels（与 RIGHT 兜底对称）
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
                && llSimilar != null && llSimilar.getVisibility() == View.VISIBLE
                && rvSimilar != null && (rvSimilar.hasFocus() || rvSimilar.findFocus() != null)
                && rvChannels != null && rvChannels.requestFocus()) {
            return true;
        }
        // v3.1.43：长按菜单键（首个重复事件）→ 提示片源检测已停用，不发起探测
        if (event != null && event.getKeyCode() == KeyEvent.KEYCODE_MENU
                && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 1) {
            retestAllFailed();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** 当前焦点 View（无焦点返回 null）。 */
    private View currentFocusView() {
        View root = getWindow() == null ? null : getWindow().getDecorView();
        return root == null ? null : root.findFocus();
    }

    /**
     * S1：只认「配置与 jar 已加载完成」后广播的就绪事件；即使在后台或销毁态收到也不崩溃。
     * event.obj 携带发出事件时的 API_URL，用于丢弃过期事件。
     */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigApplied(RefreshEvent event) {
        if (event == null || event.type != RefreshEvent.TYPE_CONFIG_APPLIED) return;
        if (destroyed || isFinishing()) return;
        if (event.obj instanceof String
                && !TextUtils.equals((String) event.obj, Hawk.get(HawkConfig.API_URL, ""))) return;
        configAppliedPending = true;
        if (pageResumed) consumePendingConfigApplied();
    }

    private void consumePendingConfigApplied() {
        if (!configAppliedPending || destroyed || isFinishing()) return;
        configAppliedPending = false;
        recomputeForCurrentApi();
    }

    /**
     * S1：按已加载完成的新配置重算右栏。取消旧匹配与在测健康会话、清空进程内健康缓存（S2）
     * 与折叠态集合，立即刷新空态，再用新 ApiConfig 快照启动 PinChannelMatcher。
     */
    private void recomputeForCurrentApi() {
        if (destroyed || isFinishing()) return;
        lastApiUrlForMatch = Hawk.get(HawkConfig.API_URL, "");
        if (currentMatch != null) {
            currentMatch.cancel();
            currentMatch = null;
        }
        for (SourceHealthTester.Session s : healthSessions.values()) {
            if (s != null) s.cancel();
        }
        healthSessions.clear();
        resortedForMatch = false;
        if (rvChannels != null) rvChannels.removeCallbacks(resortRunnable);
        // S2：配置切换作废上一配置的所有健康结论（纯内存，无合规影响）
        SourceHealthStore.clear();
        channelAdapter.setNewData(new ArrayList<ChannelEntry>());
        channelLoading = false;
        channelTotal = 0;
        // 清 adapter 后立即刷新空态；与折叠行/健康空态互斥
        updateChannelEmpty(false, null);
        // A3：相似影片按作品身份绑定，不因播放配置切换而作废，由 requestSimilarIfNeeded() 统一管理
        matchGeneration++;
        resolveBindingsThenMatch();
    }

    @Override
    protected void onPause() {
        pageResumed = false;
        // R1：离开页面清零连击计数，避免跨页面暂停残留半次连击
        if (emptyUnlockController != null) emptyUnlockController.reset();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        pageResumed = true;
        // R1：从 fromDetail=true 设置页返回后重新对齐「已解锁单击直达 / 锁定态 8 连击」模式
        syncEmptyUnlock(emptyNoSource);
        // S1：不因 API_URL 变化提前锁定 lastApiUrlForMatch，等待配置就绪事件驱动重算
        consumePendingConfigApplied();
        renderSeasonSection();
        // I4/I10：仅当页面确实没有有效焦点时才补焦，不打断用户当前焦点
        if (!channelAdapter.getData().isEmpty() && !currentFocusValid()) {
            if (!focusChannelBySourceKey(lastPlayedSourceKey)) {
                focusFirstChannel();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SEASONS || resultCode != RESULT_OK || data == null) return;
        int n = data.getIntExtra(SeasonCreditsActivity.EXTRA_SELECTED_SEASON, 0);
        if (findSeason(seasons, n) == null) return;
        // 季号统一：显示季 = 导向季 = n，片名 / 年份 / 简介 / 播放源同步切到该季
        displaySeason = n;
        guideSeason = n;
        applySeasonToMeta(n);
        // 中等 2：切季只改 guideSeason/displaySeason；lastMatchedSeason 保持 meta.season，
        // 由 lastMatchedGuideSeason 负责切季重匹配，避免后续 onMeta 误判 identityChanged 再全源检索
        // 中等 #7：写回原 Intent，进程回收重建时 readExtras 可恢复已选季与 seasons
        Intent intent = getIntent();
        if (intent != null) {
            intent.putExtra(KEY_SEASONS, seasons);
            intent.putExtra(KEY_DISPLAY_SEASON, displaySeason);
            intent.putExtra(KEY_GUIDE_SEASON, guideSeason);
        }
        renderMeta(meta);
        clearNonSeedChannels(true);
        startChannelMatch(null);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_DISPLAY_SEASON, displaySeason);
        outState.putInt(KEY_GUIDE_SEASON, guideSeason);
        if (seasons != null && !seasons.isEmpty()) {
            outState.putSerializable(KEY_SEASONS, seasons);
        }
    }

    @Override
    protected void onRestoreInstanceState(Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        if (savedInstanceState == null) return;
        if (savedInstanceState.containsKey(KEY_SEASONS)) {
            try {
                ArrayList<TmdbSeasonBrief> restored =
                        (ArrayList<TmdbSeasonBrief>) savedInstanceState.getSerializable(KEY_SEASONS);
                seasons = copySeasons(restored);
            } catch (Throwable ignored) {
            }
        }
        int savedSeason = savedInstanceState.containsKey(KEY_GUIDE_SEASON)
                ? savedInstanceState.getInt(KEY_GUIDE_SEASON, guideSeason)
                : savedInstanceState.getInt(KEY_DISPLAY_SEASON, displaySeason);
        boolean changed = savedSeason != guideSeason;
        displaySeason = savedSeason;
        guideSeason = savedSeason;
        applySeasonToMeta(savedSeason);
        renderMeta(meta);
        // 父页回收后 onActivityResult 静默丢选季：恢复后按已选季重跑导向匹配
        if (changed && !destroyed && !isFinishing()) {
            // 中等 2：同理不置 lastMatchedSeason=MIN_VALUE，由 lastMatchedGuideSeason 判定切季重匹配
            clearNonSeedChannels(true);
            startChannelMatch(null);
        }
    }

    /** v3.1.3：返回本页时优先聚焦上次起播的片源条目，找不到返回 false 由调用方回退首项。 */
    private boolean focusChannelBySourceKey(String sourceKey) {
        if (TextUtils.isEmpty(sourceKey) || channelAdapter.getData().isEmpty()) return false;
        List<ChannelEntry> data = channelAdapter.getData();
        int pos = -1;
        int fallback = -1;
        // v3.1.25：同源自名不同 id 并列时优先 (sourceKey, vodId)，找不到再退 sourceKey
        for (int i = 0; i < data.size(); i++) {
            ChannelEntry e = data.get(i);
            if (e == null || !sourceKey.equals(e.sourceKey)) continue;
            if (fallback < 0) fallback = i;
            if (!TextUtils.isEmpty(lastPlayedVodId)
                    && lastPlayedVodId.equals(e.vodId == null ? "" : e.vodId)) {
                pos = i;
                break;
            }
        }
        if (pos < 0) pos = fallback;
        if (pos < 0) return false;
        final int target = pos;
        rvChannels.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing()) return;
                if (focusInChannelList()) return;
                // 审查 I8：先滚动到目标条目，下一帧再取 ViewHolder 聚焦（目标离屏时也能命中）
                rvChannels.setSelectedPosition(target);
                rvChannels.scrollToPosition(target);
                rvChannels.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || isFinishing()) return;
                        RecyclerView.ViewHolder vh = rvChannels.findViewHolderForAdapterPosition(target);
                        View child = vh == null ? null : vh.itemView;
                        if (child != null && child.requestFocus()) return;
                        // 取不到（条目不存在/被替换）→ 回退首项
                        focusFirstChannel();
                    }
                });
            }
        });
        return true;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    /** 供调试/测试使用：当前右栏条目数。 */
    public int channelCount() {
        return channelAdapter == null ? 0 : channelAdapter.getData().size();
    }
}
