package com.github.tvbox.osc.pin.ui;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.method.MovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.UnderlineSpan;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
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
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.match.ChannelEntry;
import com.github.tvbox.osc.pin.match.PinChannelMatcher;
import com.github.tvbox.osc.pin.meta.MetaResolver;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.pin.person.PersonEntry;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.pin.person.TmdbPersonClient;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.pin.tmdb.TmdbPersonRef;
import com.github.tvbox.osc.pin.ui.adapter.PinChannelAdapter;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.dialog.DescDialog;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.SourceManager;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.0 统一影片详情页（Stremio 风格）：左栏元数据 + 右栏显示中频道的播放源列表。
 *
 * <p>所有影片点击入口（首页片单/首页推荐/搜索/快搜/片库筛选/收藏/历史）都进入本页；
 * 旧 {@code DetailActivity} 仅作为「自动起播/选集承载页」。</p>
 *
 * <p>元数据自动判定（无手动按钮）：片库详情 → 片库搜索命中 → TMDB → 原接口数据，异步不阻塞右栏。
 * v3.1.2：右栏点击片源直接起播，绝不因播放失败从右栏移除片源。
 * v3.1.3：取消绑定提醒（云盘仅作标签）；右栏 seed 置顶唯一，其余按频道管理显示源顺序稳定插入；
 * 点击片源带 {@code EXTRA_FROM_WORK_DETAIL=true} 起播，返回键直接回本页。</p>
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
    /** v3.1.9：元数据解析是否已全部结束（用于简介加载态占位，避免先闪「暂无简介」）。 */
    private boolean metaResolveDone;
    private boolean channelLoading;
    private boolean destroyed;
    /** 审查 S3：当前右栏匹配会话与代际号（取消旧会话 + 屏蔽旧回调）。 */
    private PinChannelMatcher.Session currentMatch;
    private int matchGeneration;
    /** I5：由 onProgress 缓存的可见频道总数，避免增量回调重复构造列表。 */
    private int channelTotal = 0;
    /** 审查 G4：记住已加载的封面 URL，避免同一图重复 load。 */
    private String lastImageUrl = "";
    /** v3.1.3：上次从本页起播的源，返回时优先聚焦该条目。 */
    private String lastPlayedSourceKey = "";
    /** v3.1.4：简介页导演/主演无 TMDB id 时异步反查人物（seq 屏蔽过期回调 + 防重复点击）。 */
    private int personLookupSeq;
    private long lastPersonClickAt;
    private String personLookupKey = "";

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
        String seedType = safe(b.getString(WorkEntry.WD_SEED_TYPE, ""));
        String seedArea = safe(b.getString(WorkEntry.WD_SEED_AREA, ""));
        String seedLang = safe(b.getString(WorkEntry.WD_SEED_LANG, ""));
        String seedActor = safe(b.getString(WorkEntry.WD_SEED_ACTOR, ""));
        String seedDirector = safe(b.getString(WorkEntry.WD_SEED_DIRECTOR, ""));
        String seedPic = safe(b.getString(WorkEntry.WD_SEED_PIC, ""));
        int seedYear = b.getInt(WorkEntry.WD_SEED_YEAR, 0);

        if (meta.year <= 0 && seedYear > 0) meta.year = seedYear;
        if (TextUtils.isEmpty(meta.poster) && !seedPic.isEmpty()) meta.poster = seedPic;
        // v3.1.6：详情页简介仅使用 TMDB 简介（MetaResolver 用 TMDB overview/overviewEn 覆盖）；
        // 原接口 seed 的简介（seedDes）不再采用，属于脏数据。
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

        bindPersonLine(tvDirectors, "导演：", m.directorPersons, m.directors, 5);
        bindPersonLine(tvCast, "主演：", m.castPersons, m.cast, 8);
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

    // ---------------- v3.1.4：导演/主演人物链接 ----------------

    /**
     * 渲染「导演：A / B」「主演：C / D」：有 TMDB 人物引用（id+name）优先，否则退化为纯姓名列表（id=0）。
     * 人名设为点击链接（主题色 02F8E1 + 下划线）；不参与 TV 焦点（沿用左栏 focusable=false，焦点仍默认落右栏片源）。
     */
    private void bindPersonLine(final TextView tv, String label, List<TmdbPersonRef> refs,
                                List<String> names, int max) {
        if (tv == null) return;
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
        if (list.isEmpty()) {
            tv.setVisibility(View.GONE);
            return;
        }
        tv.setVisibility(View.VISIBLE);
        final int linkColor = mContext.getResources().getColor(R.color.color_02F8E1);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(label);
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(" / ");
            final TmdbPersonRef ref = list.get(i);
            SpannableString span = new SpannableString(ref.name);
            span.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    onPersonLinkClick(ref);
                }

                @Override
                public void updateDrawState(TextPaint ds) {
                    super.updateDrawState(ds);
                    ds.setColor(linkColor);
                    ds.setUnderlineText(true);
                }
            }, 0, span.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new ForegroundColorSpan(linkColor), 0, span.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new UnderlineSpan(), 0, span.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(span);
        }
        tv.setText(sb);
        // 审查 I5：仅处理 ACTION_UP 命中链接的自定义 MovementMethod（不用 LinkMovementMethod，
        // 避免其消费 DOWN/MOVE 导致左栏 ScrollView 触摸滑动被吞）
        tv.setMovementMethod(LINK_CLICK_ONLY_MOVEMENT);
        tv.setHighlightColor(Color.TRANSPARENT);
        tv.setFocusable(false);
    }

    /** 只响应「抬起时命中链接」的 MovementMethod：DOWN/MOVE 一律不消费，拖动交给外层 ScrollView。 */
    private static final MovementMethod LINK_CLICK_ONLY_MOVEMENT = new MovementMethod() {
        @Override
        public void initialize(TextView widget, Spannable text) {
        }

        @Override
        public boolean onKeyDown(TextView widget, Spannable text, int keyCode, KeyEvent event) {
            return false;
        }

        @Override
        public boolean onKeyUp(TextView widget, Spannable text, int keyCode, KeyEvent event) {
            return false;
        }

        @Override
        public boolean onKeyOther(TextView view, Spannable text, KeyEvent event) {
            return false;
        }

        @Override
        public void onTakeFocus(TextView view, Spannable text, int direction) {
        }

        @Override
        public boolean onTrackballEvent(TextView widget, Spannable text, MotionEvent event) {
            return false;
        }

        @Override
        public boolean canSelectArbitrarily() {
            return false;
        }

        @Override
        public boolean onGenericMotionEvent(TextView widget, Spannable text, MotionEvent event) {
            return false;
        }

        @Override
        public boolean onTouchEvent(TextView widget, Spannable buffer, MotionEvent event) {
            if (event == null || event.getAction() != MotionEvent.ACTION_UP) return false;
            int x = (int) event.getX();
            int y = (int) event.getY();
            x -= widget.getTotalPaddingLeft();
            y -= widget.getTotalPaddingTop();
            x += widget.getScrollX();
            y += widget.getScrollY();
            Layout layout = widget.getLayout();
            if (layout == null) return false;
            if (y < 0 || y > layout.getHeight()) return false;
            int line = layout.getLineForVertical(y);
            if (x < layout.getLineLeft(line) || x > layout.getLineRight(line)) return false;
            int off = layout.getOffsetForHorizontal(line, x);
            ClickableSpan[] links = buffer.getSpans(off, off, ClickableSpan.class);
            if (links == null || links.length == 0) return false;
            links[0].onClick(widget);
            return true;
        }
    };

    /** 点击导演/主演：有 TMDB id 直接进人物页；无 id（本地库/seed 姓名）走 TMDB 反查后打开。 */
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
        if (name.equals(personLookupKey)) return; // 同名查询进行中：忽略重复点击
        if (!com.github.tvbox.osc.pin.tmdb.TmdbClient.available()) {
            Toast.makeText(mContext, "未配置 TMDB 凭据，无法查找该影人", Toast.LENGTH_SHORT).show();
            return;
        }
        personLookupKey = name;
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
                        personLookupKey = "";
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
        if (entry == null) return;
        List<ChannelEntry> data = channelAdapter.getData();
        // seed 唯一置顶：已有 seed（无论 sourceKey 是否相同）一律原位替换 index 0，不重复插入
        if (entry.seed) {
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
        // 同 sourceKey 非 seed 条目原位替换（不移动、不抢焦、不动 header）
        for (int i = 0; i < data.size(); i++) {
            ChannelEntry old = data.get(i);
            if (old == null || old.seed) continue;
            if (TextUtils.equals(old.sourceKey, entry.sourceKey)) {
                data.set(i, entry);
                channelAdapter.notifyItemChanged(i);
                updateChannelEmpty(false, null);
                return;
            }
        }
        // 其余按 SourceManager.getVisibleSources() 用户顺序稳定插入（未知源视为末尾，保持到达顺序）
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
        int insertAt = data.size();
        int start = (!data.isEmpty() && data.get(0) != null && data.get(0).seed) ? 1 : 0;
        for (int i = start; i < data.size(); i++) {
            ChannelEntry old = data.get(i);
            int oldRank = old == null ? Integer.MAX_VALUE : sourceRank(rank, old.sourceKey);
            if (oldRank > newRank) {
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

    private static int sourceRank(LinkedHashMap<String, Integer> rank, String sourceKey) {
        if (rank == null || TextUtils.isEmpty(sourceKey)) return Integer.MAX_VALUE;
        Integer idx = rank.get(sourceKey);
        return idx == null ? Integer.MAX_VALUE : idx.intValue();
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
        playDirect(entry);
    }

    /**
     * 直接起播：电影（{@code meta.isMovie()}）保持挂 {@code EXTRA_AUTO_PLAY} 直接全屏起播；
     * v3.1.4-A：剧集/综艺/动画/类型未知（workType 空或未知）不传 autoPlay/Flag/Index，
     * 进入 DetailActivity 原版详情界面作为线路+剧集选择页（用户选集后再全屏）。
     */
    private void playDirect(ChannelEntry entry) {
        lastPlayedSourceKey = entry.sourceKey == null ? "" : entry.sourceKey;
        boolean movie = meta != null && meta.isMovie();
        Intent intent = new Intent(mContext, DetailActivity.class);
        intent.putExtra("id", entry.vodId);
        intent.putExtra("sourceKey", entry.sourceKey);
        intent.putExtra("title", TextUtils.isEmpty(meta.title) ? entry.vodName : meta.title);
        intent.putExtra("picture", TextUtils.isEmpty(meta.poster) ? entry.pic : meta.poster);
        if (movie) {
            intent.putExtra(DetailActivity.EXTRA_AUTO_PLAY, true);
        }
        intent.putExtra(DetailActivity.EXTRA_FROM_WORK_DETAIL, true);
        startActivity(intent);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        // v3.1.4：屏蔽在途人物反查回调
        personLookupSeq++;
        personLookupKey = "";
        // 审查 S3：取消正在进行的频道匹配，注销观察者并清理超时
        if (currentMatch != null) {
            currentMatch.cancel();
            currentMatch = null;
        }
        matchGeneration++;
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // I4/I10：仅当页面确实没有有效焦点时才补焦，不打断用户当前焦点
        if (!channelAdapter.getData().isEmpty() && !currentFocusValid()) {
            if (!focusChannelBySourceKey(lastPlayedSourceKey)) {
                focusFirstChannel();
            }
        }
    }

    /** v3.1.3：返回本页时优先聚焦上次起播的片源条目，找不到返回 false 由调用方回退首项。 */
    private boolean focusChannelBySourceKey(String sourceKey) {
        if (TextUtils.isEmpty(sourceKey) || channelAdapter.getData().isEmpty()) return false;
        List<ChannelEntry> data = channelAdapter.getData();
        int pos = -1;
        for (int i = 0; i < data.size(); i++) {
            ChannelEntry e = data.get(i);
            if (e != null && sourceKey.equals(e.sourceKey)) {
                pos = i;
                break;
            }
        }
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
