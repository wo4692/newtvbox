package com.github.tvbox.osc.pin.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.lifecycle.ViewModelProvider;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.match.ChannelEntry;
import com.github.tvbox.osc.pin.match.PinChannelMatcher;
import com.github.tvbox.osc.pin.meta.MetaResolver;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.pin.ui.adapter.PinChannelAdapter;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.dialog.DescDialog;
import com.github.tvbox.osc.ui.dialog.TipDialog;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.SourceManager;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.0 统一影片详情页（Stremio 风格）：左栏元数据 + 右栏显示中频道的播放源列表。
 *
 * <p>所有影片点击入口（首页片单/首页推荐/搜索/快搜/片库筛选/收藏/历史）都进入本页；
 * 旧 {@code DetailActivity} 仅作为「预检通过后的自动起播/选集承载页」。</p>
 *
 * <p>元数据自动判定（无手动按钮）：片库详情 → 片库搜索命中 → TMDB → 原接口数据，异步不阻塞右栏。
 * v3.1.2：右栏点击片源直接起播（仅在需绑定账号且未标记已绑定时弹一次温和提醒），
 * 绝不因播放失败从右栏移除片源，播放器原生错误原样展示。</p>
 */
public class WorkDetailActivity extends BaseActivity {

    private SourceViewModel sourceViewModel;

    private ImageView ivBackdrop;
    private TextView tvTitle;
    private TextView tvAltTitle;
    private TextView tvMetaLine;
    private TextView tvOverview;
    private TextView tvDirectors;
    private TextView tvCast;
    private TextView tvOriginNote;
    private TextView tvChannelHeader;
    private TextView tvChannelEmpty;
    private ProgressBar pbChannelLoading;
    private TvRecyclerView rvChannels;

    private PinChannelAdapter channelAdapter;

    private WorkMeta meta = new WorkMeta();

    private String seedSourceKey = "";
    private String seedVodId = "";
    private String seedVodName = "";

    private String matchedTitle = "";
    private boolean channelLoading;
    private boolean destroyed;
    /** 审查 S3：当前右栏匹配会话与代际号（取消旧会话 + 屏蔽旧回调）。 */
    private PinChannelMatcher.Session currentMatch;
    private int matchGeneration;
    /** I5：由 onProgress 缓存的可见频道总数，避免增量回调重复构造列表。 */
    private int channelTotal = 0;
    /** I9：账号绑定提醒弹窗引用，onDestroy 时 dismiss 防泄漏。 */
    private TipDialog bindRemindDialog;
    /** 审查 G4：记住已加载的封面 URL，避免同一图重复 load。 */
    private String lastImageUrl = "";

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_work_detail;
    }

    @Override
    protected void init() {
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        bindViews();
        readExtras();
        renderMeta(meta);
        startMetaResolve();
        startChannelMatch();
    }

    private void bindViews() {
        ivBackdrop = findViewById(R.id.ivBackdrop);
        tvTitle = findViewById(R.id.tvTitle);
        tvAltTitle = findViewById(R.id.tvAltTitle);
        tvMetaLine = findViewById(R.id.tvMetaLine);
        tvOverview = findViewById(R.id.tvOverview);
        tvDirectors = findViewById(R.id.tvDirectors);
        tvCast = findViewById(R.id.tvCast);
        tvOriginNote = findViewById(R.id.tvOriginNote);
        tvChannelHeader = findViewById(R.id.tvChannelHeader);
        tvChannelEmpty = findViewById(R.id.tvChannelEmpty);
        pbChannelLoading = findViewById(R.id.pbChannelLoading);
        rvChannels = findViewById(R.id.rvChannels);

        rvChannels.setHasFixedSize(false);
        rvChannels.setLayoutManager(new V7LinearLayoutManager(mContext, 1, false));
        channelAdapter = new PinChannelAdapter();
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
    }

    private void readExtras() {
        Intent intent = getIntent();
        Bundle b = intent == null ? null : intent.getExtras();
        meta = new WorkMeta();
        if (b == null) return;
        meta.pinId = b.getLong(WorkEntry.WD_PIN_ID, 0L);
        meta.tmdbId = b.getLong(WorkEntry.WD_TMDB_ID, 0L);
        meta.title = safe(b.getString(WorkEntry.WD_TITLE, ""));
        meta.titleOrig = safe(b.getString(WorkEntry.WD_TITLE_ORIG, ""));
        meta.year = b.getInt(WorkEntry.WD_YEAR, 0);
        meta.poster = safe(b.getString(WorkEntry.WD_POSTER, ""));
        meta.workType = safe(b.getString(WorkEntry.WD_WORK_TYPE, ""));
        seedSourceKey = safe(b.getString(WorkEntry.WD_SEED_SOURCE_KEY, ""));
        seedVodId = safe(b.getString(WorkEntry.WD_SEED_VOD_ID, ""));
        seedVodName = meta.title;
        // seed 原接口字段（TMDB 不可用/失败时用它填同一布局）
        String seedTitle = meta.title;
        String seedDes = safe(b.getString(WorkEntry.WD_SEED_DES, ""));
        String seedType = safe(b.getString(WorkEntry.WD_SEED_TYPE, ""));
        String seedArea = safe(b.getString(WorkEntry.WD_SEED_AREA, ""));
        String seedLang = safe(b.getString(WorkEntry.WD_SEED_LANG, ""));
        String seedActor = safe(b.getString(WorkEntry.WD_SEED_ACTOR, ""));
        String seedDirector = safe(b.getString(WorkEntry.WD_SEED_DIRECTOR, ""));
        String seedPic = safe(b.getString(WorkEntry.WD_SEED_PIC, ""));
        int seedYear = b.getInt(WorkEntry.WD_SEED_YEAR, 0);

        if (meta.year <= 0 && seedYear > 0) meta.year = seedYear;
        if (TextUtils.isEmpty(meta.poster) && !seedPic.isEmpty()) meta.poster = seedPic;
        meta.overview = seedDes;
        if (TextUtils.isEmpty(meta.workType) && !seedType.isEmpty()) meta.workType = mapSeedType(seedType);
        if (!TextUtils.isEmpty(seedDirector)) meta.directors = splitNames(seedDirector);
        if (!TextUtils.isEmpty(seedActor)) meta.cast = splitNames(seedActor);
        // 审查 I5/Q10：地区 / 语言放独立字段，不再塞进题材区（genres 只放真正的题材）
        meta.area = seedArea;
        meta.language = seedLang;
        meta.origin = WorkMeta.ORIGIN_LOCAL;
        if (TextUtils.isEmpty(meta.title)) meta.title = seedTitle;
        if (TextUtils.isEmpty(meta.title) && !TextUtils.isEmpty(seedVodName)) meta.title = seedVodName;
    }

    /**
     * 原接口 type → 片库频道枚举（审查 S5：明确规则，未知返回空串，不再默认电影）。
     * <ul>
     *   <li>动画 / 动漫 / 番剧 → anime</li>
     *   <li>综艺 / 真人秀 / 脱口秀 / 晚会 / 纪录 → variety</li>
     *   <li>电视剧 / 连续剧 / 剧集 / 国产剧 / 美剧 / 韩剧 / 日剧 / 港剧 / 台剧（及 "剧" 结尾）→ series</li>
     *   <li>电影 / 电影片 / 以「片」结尾（喜剧片 / 剧情片 / 动作片 / 科幻片 / 恐怖片 / 爱情片 / 战争片 / 动画片…）→ movie</li>
     * </ul>
     */
    static String mapSeedType(String seedType) {
        String t = seedType == null ? "" : seedType.trim().toLowerCase(java.util.Locale.ROOT);
        if (t.isEmpty()) return "";
        if (t.contains("动画") || t.contains("动漫") || t.contains("番剧")) return PinConfig.CH_ANIME;
        if (t.contains("综艺") || t.contains("真人秀") || t.contains("脱口秀")
                || t.contains("晚会") || t.contains("纪录")) {
            return PinConfig.CH_VARIETY;
        }
        if (t.contains("电视剧") || t.contains("连续剧") || t.contains("剧集")
                || t.contains("国产剧") || t.contains("美剧") || t.contains("韩剧")
                || t.contains("日剧") || t.contains("港剧") || t.contains("台剧")
                || t.endsWith("剧")) {
            return PinConfig.CH_SERIES;
        }
        if (t.contains("电影") || t.endsWith("片")) return PinConfig.CH_MOVIE;
        return "";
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

        String overview = TextUtils.isEmpty(m.overview) ? "暂无简介" : m.overview;
        tvOverview.setText(overview);

        String directors = WorkMeta.join(m.directors, 5, " / ");
        if (TextUtils.isEmpty(directors)) {
            tvDirectors.setVisibility(View.GONE);
        } else {
            tvDirectors.setVisibility(View.VISIBLE);
            tvDirectors.setText("导演：" + directors);
        }
        String cast = WorkMeta.join(m.cast, 8, " / ");
        if (TextUtils.isEmpty(cast)) {
            tvCast.setVisibility(View.GONE);
        } else {
            tvCast.setVisibility(View.VISIBLE);
            tvCast.setText("主演：" + cast);
        }
        tvOriginNote.setText(m.originNote());

        // v3.1.1：16:9 容器；有横图（TMDB backdrop / seed backdrop）→ 满铺 CENTER_CROP；
        // 只有竖版海报 → FIT_CENTER 完整显示不裁切（左右露容器底色）
        boolean hasBackdrop = !TextUtils.isEmpty(m.backdrop);
        String image = hasBackdrop ? m.backdrop : (!TextUtils.isEmpty(m.posterHd) ? m.posterHd : m.poster);
        if (!TextUtils.isEmpty(image)) {
            String imageKey = (hasBackdrop ? "b|" : "p|") + image;
            if (!imageKey.equals(lastImageUrl)) {
                lastImageUrl = imageKey;
                int w = backdropWidthPx();
                int h = Math.max(1, Math.round(w * 9f / 16f));
                if (hasBackdrop) {
                    ImgUtil.load(image, ivBackdrop, AutoSizeUtils.mm2px(mContext, 10), w, h, m.title);
                } else {
                    ImgUtil.load(image, ivBackdrop, 0, w, h, m.title, ImageView.ScaleType.FIT_CENTER);
                }
            }
        } else {
            lastImageUrl = "";
            ivBackdrop.setImageDrawable(ImgUtil.createTextDrawable(TextUtils.isEmpty(m.title) ? "TVBox" : m.title));
        }
    }

    /** 左栏（weight 42）图片区的实际可用宽度。 */
    private int backdropWidthPx() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int leftW = Math.round(screenW * 0.42f);
        int padding = AutoSizeUtils.mm2px(mContext, 40) + AutoSizeUtils.mm2px(mContext, 20);
        int w = leftW - padding;
        return w < 1 ? 1 : w;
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
                meta = resolved;
                renderMeta(meta);
                // 审查 I1：元数据给出更准确的片名时（含初始标题为空的情况），
                // 只要右栏还只有 seed 条目就用新片名再匹配一次
                String newTitle = TextUtils.isEmpty(meta.title) ? meta.titleOrig : meta.title;
                if (!TextUtils.isEmpty(newTitle)
                        && !PinText.norm(newTitle).equals(PinText.norm(matchedTitle))
                        && !hasNonSeedChannel()) {
                    startChannelMatch();
                }
            }
        });
    }

    // ---------------- 右栏片源列表 ----------------

    private void startChannelMatch() {
        if (destroyed) return;
        // 审查 S3：先取消旧会话，并用代际号隔离旧回调
        if (currentMatch != null) {
            currentMatch.cancel();
            currentMatch = null;
        }
        final int gen = ++matchGeneration;
        String title = TextUtils.isEmpty(meta.title) ? meta.titleOrig : meta.title;
        matchedTitle = title;
        channelLoading = true;
        seedVodName = TextUtils.isEmpty(meta.title) ? seedVodName : meta.title;
        showChannelLoading(true);
        currentMatch = PinChannelMatcher.match(this, sourceViewModel, meta, seedSourceKey, seedVodId, seedVodName,
                new PinChannelMatcher.Callback() {
                    @Override
                    public void onChannel(ChannelEntry entry) {
                        if (gen != matchGeneration || destroyed || isFinishing() || entry == null) return;
                        addChannelEntry(entry);
                    }

                    @Override
                    public void onProgress(int matched, int total, boolean timedOut, boolean failed) {
                        if (gen != matchGeneration || destroyed || isFinishing()) return;
                        channelTotal = total;
                        tvChannelHeader.setText("播放源 · 已匹配 " + matched + " / 共 " + total + " 个频道");
                    }

                    @Override
                    public void onDone(boolean timedOut, String failureReason) {
                        if (gen != matchGeneration || destroyed || isFinishing()) return;
                        currentMatch = null;
                        channelLoading = false;
                        showChannelLoading(false);
                        // R1：早退（无可见源/无片名）时无 onProgress，补写最终 header 防残留「正在检索」
                        tvChannelHeader.setText("播放源 · 已匹配 " + channelAdapter.getData().size()
                                + " / 共 " + channelTotal + " 个频道");
                        updateChannelEmpty(timedOut, failureReason);
                        // I4：仅当页面确实没有有效焦点时才补焦，绝不抢走左栏简介焦点
                        if (!currentFocusValid()) focusFirstChannel();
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

    private void addChannelEntry(ChannelEntry entry) {
        List<ChannelEntry> data = channelAdapter.getData();
        for (int i = 0; i < data.size(); i++) {
            ChannelEntry old = data.get(i);
            if (old == null) continue;
            if (old.seed == entry.seed && TextUtils.equals(old.sourceKey, entry.sourceKey)) {
                data.set(i, entry);
                channelAdapter.notifyItemChanged(i);
                updateChannelEmpty(false, null);
                return;
            }
        }
        if (entry.seed) {
            data.add(0, entry);
            channelAdapter.notifyItemInserted(0);
        } else {
            data.add(entry);
            channelAdapter.notifyItemInserted(data.size() - 1);
        }
        updateChannelEmpty(false, null);
        // I4/I5：增量刷新不覆盖进度 header、不抢已有焦点
        if (!currentFocusValid()) focusFirstChannel();
    }

    private void showChannelLoading(boolean show) {
        pbChannelLoading.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            tvChannelHeader.setText("播放源 · 正在检索显示的频道…");
        }
    }

    /** 仅管理空态显隐与文案；进度 header 统一由 onProgress 驱动（I5）。 */
    private void updateChannelEmpty(boolean timedOut, String failureReason) {
        int count = channelAdapter.getData().size();
        if (count > 0 || channelLoading) {
            tvChannelEmpty.setVisibility(View.GONE);
            return;
        }
        tvChannelEmpty.setVisibility(View.VISIBLE);
        String tip;
        if (channelTotal <= 0) {
            tip = "尚无已启用的频道\n请先在「设置 - 频道管理」中启用数据源";
        } else if (TextUtils.isEmpty(matchedTitle)) {
            tip = "缺少影片名称，无法匹配播放源";
        } else if (timedOut) {
            tip = "部分频道响应超时，可返回后重试";
        } else if (!TextUtils.isEmpty(failureReason)) {
            tip = "部分频道" + failureReason + "，可返回后重试";
        } else {
            tip = "该影片在已启用频道中暂无播放源";
        }
        tvChannelEmpty.setText(tip);
    }

    /**
     * 右栏聚焦（审查 I10）：只在「当前焦点还没落在右栏列表项」且列表非空时聚焦首项；
     * 空态时不抢焦点，仅在页面没有焦点时把焦点交给左栏可聚焦的简介。
     */
    private void focusFirstChannel() {
        if (destroyed || isFinishing()) return;
        if (channelAdapter.getData().isEmpty()) {
            if (currentFocusValid()) return;
            if (tvOverview != null && tvOverview.isFocusable() && tvOverview.getVisibility() == View.VISIBLE) {
                tvOverview.requestFocus();
            }
            return;
        }
        if (focusInChannelList()) return;
        rvChannels.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing()) return;
                if (focusInChannelList()) return;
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
        return focus != null && focus.getVisibility() == View.VISIBLE;
    }

    // ---------------- 点源即播 ----------------

    private void onChannelClicked(final ChannelEntry entry) {
        if (entry == null || destroyed || isFinishing()) return;
        SourceBean bean = ApiConfig.get().getSource(entry.sourceKey);
        if (bean == null) {
            Toast.makeText(mContext, "该数据源已失效", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean remind = FilterEngine.isAccountRequired(bean)
                && !SourceManager.isBound(entry.sourceKey);
        if (remind) showBindRemind(entry);
        else playDirect(entry);
    }

    /** 仅对「需绑定账号且未标记已绑定」的源弹一次温和提醒；确认后照常起播。 */
    private void showBindRemind(final ChannelEntry entry) {
        if (bindRemindDialog != null) {
            try {
                bindRemindDialog.dismiss();
            } catch (Throwable ignored) {
            }
            bindRemindDialog = null;
        }
        final TipDialog[] holder = new TipDialog[1];
        holder[0] = new TipDialog(mContext,
                "该频道可能需要网盘/账号授权，若无法播放请到「设置 - 频道管理」标记为已绑定账号",
                "继续播放", "取消", new TipDialog.OnListener() {
                    @Override
                    public void left() {
                        if (holder[0] != null) holder[0].dismiss();
                        if (bindRemindDialog == holder[0]) bindRemindDialog = null;
                        if (!destroyed && !isFinishing()) playDirect(entry);
                    }

                    @Override
                    public void right() {
                        if (holder[0] != null) holder[0].dismiss();
                        if (bindRemindDialog == holder[0]) bindRemindDialog = null;
                    }

                    @Override
                    public void cancel() {
                        if (bindRemindDialog == holder[0]) bindRemindDialog = null;
                    }
                });
        bindRemindDialog = holder[0];
        bindRemindDialog.show();
    }

    /** 直接起播：不传 flag/index，沿用 DetailActivity 的续播与选集逻辑。 */
    private void playDirect(ChannelEntry entry) {
        Intent intent = new Intent(mContext, DetailActivity.class);
        intent.putExtra("id", entry.vodId);
        intent.putExtra("sourceKey", entry.sourceKey);
        intent.putExtra("title", TextUtils.isEmpty(meta.title) ? entry.vodName : meta.title);
        intent.putExtra("picture", TextUtils.isEmpty(meta.poster) ? entry.pic : meta.poster);
        intent.putExtra(DetailActivity.EXTRA_AUTO_PLAY, true);
        startActivity(intent);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        // 审查 S3：取消正在进行的频道匹配，注销观察者并清理超时
        if (currentMatch != null) {
            currentMatch.cancel();
            currentMatch = null;
        }
        // I9：弹窗期间销毁 Activity 时主动关闭，防 WindowLeaked
        if (bindRemindDialog != null) {
            try {
                bindRemindDialog.dismiss();
            } catch (Throwable ignored) {
            }
            bindRemindDialog = null;
        }
        matchGeneration++;
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // I4/I10：仅当页面确实没有有效焦点时才补焦，不打断用户当前焦点
        if (!channelAdapter.getData().isEmpty() && !currentFocusValid()) {
            focusFirstChannel();
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    /** 供调试/测试使用：当前右栏条目数。 */
    public int channelCount() {
        return channelAdapter == null ? 0 : channelAdapter.getData().size();
    }
}
