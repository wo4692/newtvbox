package com.github.tvbox.osc.pin.search;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.lifecycle.ViewModelProvider;

import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.util.SeasonTitle;
import com.github.tvbox.osc.util.SourceManager;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.lzy.okgo.OkGo;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * v3.1.19 原版源站搜索（逐源兜底搜索）控制器：给 {@code TmdbSearchController} 的搜索页追加
 * 「源站搜索」分区使用（TMDB 无该季 / 带季查询 / TMDB 影视结果为空时兜底）。
 *
 * <p>实现要点：</p>
 * <ul>
 *   <li>源：{@link SourceManager#getVisibleSources()} 中 {@code isSearchable()} 且
 *       {@code type ∈ {0,1,3,4}} 的可见源（{@link SourceViewModel#getSearch(String, String, String)}
 *       只支持这 4 种类型，其它类型会直接回空结果）；</li>
 *   <li>每源发 {@link SeasonTitle#variants(String, int)}（最多 2 个：原词 + 基名）两个请求，
 *       token 形如 {@code legacy_<seq>_<batch>_<sourceKey>}（唯一，{@code <batch>} 为变体下标）；</li>
 *   <li>结果取 {@link RefreshEvent#TYPE_SEARCH_RESULT}（{@code SourceViewModel} 的 {@code searchResult}
 *       分支才会发该事件，且 {@link AbsXml#searchToken} 会回传我们传入的 token），
 *       按 token 归集到对应源，<b>不依赖共享的 searchResult LiveData</b>；</li>
 *   <li>并发：同时最多 {@value #MAX_CONCURRENCY} 个源在途；单源超时 {@value #SOURCE_TIMEOUT_MS}ms、
 *       总超时动态计算（v3.1.19 N2：{@code max(25000, ceil(源数/并发) × 8000)}，硬上限 60000ms）；
 *       每源最多 {@value #MAX_ITEMS_PER_SOURCE} 条，
 *       按 {@code sourceKey|id} 去重，过滤 {@code folder} 目录项与空 id；</li>
 *   <li>渐进展示：每个响应到达即回调 {@code onItems(…, done=false)}，该源全部变体返回或超时后
 *       回调 {@code onItems(…, done=true)}；全部源结束或总超时回调 {@code onDone}；</li>
 *   <li>可取消：{@link #cancel()}/{@link #destroy()} 递增 seq 丢弃迟到回调、注销 EventBus 并关闭线程池。
 *       v3.1.19 N3：token 已作为 OkGo tag（{@code SourceViewModel.getSearch(sourceKey, wd, token)}
 *       的 requestTag），取消/单源结束时按 token 精确 {@code cancelTag(token)} 取消在途请求，
 *       不触碰其它搜索链路；同时仍以 seq 丢弃已到达的迟到回调；</li>
 *   <li>v3.1.22：带季查询在 {@link #collect} 阶段即按 {@link SeasonTitle#matches} 硬过滤，
 *       只保留季号一致 + 基名一致的条目（中文数字与阿拉伯数字等价），绝不再回退无季或相似影片；</li>
 *   <li>v3.1.30：无季查询在 {@link #collect} 阶段增加相关性守门 —— 片名归一包含查询词即放行
 *       （含「片名 主演:xxx」这类网盘混杂标题），人名场景额外放行 {@code actor}/{@code director}
 *       归一包含查询词的条目；口径与 {@code TmdbSearchParser.scoreOf} 完全一致（全串归一包含，
 *       不分词、不拼音、不单字 OR），绝不按片名严格包含一刀切误杀合法片源。</li>
 * </ul>
 *
 * <p>线程模型：所有状态只在主线程读写（start / EventBus MAIN 回调 / Handler 主线程超时）；
 * 仅「发起请求」这一步放到工作线程（type=3 爬虫的 {@code searchContent} 是同步阻塞调用）。</p>
 */
public final class LegacySourceSearchController {

    /** 同时并发的源数量。 */
    private static final int MAX_CONCURRENCY = 5;
    /** 单源超时。 */
    private static final long SOURCE_TIMEOUT_MS = 8000L;
    /** 总超时下限（源少时至少给 25s）。 */
    private static final long TOTAL_TIMEOUT_MIN_MS = 25000L;
    /** 总超时硬上限（v3.1.19 N2：源多时按「波数 × 单源超时」放大，但不无限放大）。 */
    private static final long TOTAL_TIMEOUT_MAX_MS = 60000L;
    /** 每源最多展示条数。 */
    private static final int MAX_ITEMS_PER_SOURCE = 20;
    /** 每源搜索词变体数（原词 + 基名）。 */
    private static final int MAX_VARIANTS = 2;

    /** 结果回调（全部主线程）。 */
    public interface Callback {
        /** 某源当前累计条目（渐进更新）；{@code done=true} 表示该源已结束（全部变体返回或超时）。 */
        void onItems(List<Movie.Video> items, String sourceKey, boolean done);

        /** 进度：{@code done}/{@code total} 个源已结束。 */
        void onProgress(int done, int total);

        /** 全部结束（{@code timedOut=true} 表示总超时或提前结束）。 */
        void onDone(boolean timedOut);
    }

    /** 单源在途状态。 */
    private final class SourceSlot {
        final String sourceKey;
        /** 该源各变体 token（与请求词一一对应）。 */
        final List<String> tokens = new ArrayList<>();
        /** 尚未返回的 token。 */
        final List<String> pending = new ArrayList<>();
        final List<Movie.Video> items = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        boolean finished;
        final Runnable timeout = new Runnable() {
            @Override
            public void run() {
                if (!finished) finishSource(SourceSlot.this, true);
            }
        };

        SourceSlot(String sourceKey) {
            this.sourceKey = sourceKey;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinkedHashMap<String, SourceSlot> slots = new LinkedHashMap<>();
    /** token → sourceKey（token 反查，避免 sourceKey 内含下划线导致解析歧义）。 */
    private final HashMap<String, String> tokenToSource = new HashMap<>();
    private final List<SourceBean> queue = new ArrayList<>();
    private final Runnable totalTimeout = new Runnable() {
        @Override
        public void run() {
            finish(true);
        }
    };

    private Activity owner;
    private SourceViewModel sourceViewModel;
    private Callback callback;
    private ExecutorService executor;
    private String query = "";
    /** v3.1.30：TMDB 命中影人且无影视结果时，人名场景允许按 actor/director 匹配源站片源。 */
    private boolean personQuery;
    private int seq;
    private int total;
    private int done;
    private int active;
    private volatile boolean running;
    /** v3.1.19 M3：onDone 幂等标志（任何早退/正常结束/超时都恰好回调一次 onDone）。 */
    private boolean doneFired;
    private boolean registered;

    public void start(Activity owner, String query) {
        start(owner, query, null, false);
    }

    /** 开始搜索（会先取消上一次）。{@code callback} 可为 null（只关心完成与否时）。 */
    public void start(final Activity owner, final String query, final Callback callback) {
        start(owner, query, callback, false);
    }

    /**
     * 开始搜索（v3.1.30 相关性守门）。{@code personQuery=true} 表示本轮查询命中了 TMDB 影人且无影视结果，
     * 允许无季源站条目通过 {@code actor} / {@code director} 命中；片名包含查询词（含混杂标题）始终放行。
     */
    public void start(final Activity owner, final String query, final Callback callback,
                      final boolean personQuery) {
        cancel();
        this.owner = owner;
        this.callback = callback;
        this.query = query == null ? "" : query.trim();
        this.personQuery = personQuery;
        this.seq++;
        this.total = 0;
        this.done = 0;
        this.active = 0;
        // v3.1.19 M3：进入即视为“已启动”，此后任何早退（无源/无词/owner 无效/异常）都由 finish()
        // 统一回调恰好一次 onDone，绝不让调用方停在“搜索中”。
        this.doneFired = false;
        this.running = true;
        if (owner == null || !ownerAlive() || TextUtils.isEmpty(this.query)) {
            finish(false);
            return;
        }
        try {
            if (!(owner instanceof androidx.lifecycle.ViewModelStoreOwner)) {
                sourceViewModel = null;
            } else {
                // SourceViewModel 与宿主 Activity 同域（同一 ViewModelStore），不新建独立实例
                sourceViewModel = new ViewModelProvider(
                        (androidx.lifecycle.ViewModelStoreOwner) owner).get(SourceViewModel.class);
            }
        } catch (Throwable th) {
            sourceViewModel = null;
        }
        if (sourceViewModel == null) {
            finish(false);
            return;
        }
        queue.clear();
        for (SourceBean bean : visibleSearchableSources()) {
            queue.add(bean);
        }
        total = queue.size();
        register();
        if (callback != null) callback.onProgress(done, total);
        if (total <= 0) {
            finish(false);
            return;
        }
        handler.removeCallbacks(totalTimeout);
        handler.postDelayed(totalTimeout, totalTimeoutMs(total));
        dispatch();
    }

    /**
     * v3.1.19 N2：总超时 = max(25s, ceil(源数/并发) × 单源 8s)，硬上限 60s。
     * 避免源多时（例如 20 个源 4 波）第 4 波还没发出就被 25s 收口，结果永远看不到。
     */
    private static long totalTimeoutMs(int sourceCount) {
        long waves = (Math.max(1, sourceCount) + MAX_CONCURRENCY - 1) / MAX_CONCURRENCY;
        long computed = waves * SOURCE_TIMEOUT_MS;
        if (computed < TOTAL_TIMEOUT_MIN_MS) computed = TOTAL_TIMEOUT_MIN_MS;
        if (computed > TOTAL_TIMEOUT_MAX_MS) computed = TOTAL_TIMEOUT_MAX_MS;
        return computed;
    }

    /**
     * 取消本次搜索（静默，不回调 onDone）：递增 seq 丢弃迟到回调、取消在途请求、注销 EventBus、关闭线程池。
     */
    public void cancel() {
        running = false;
        // 递增 seq：旧 token（legacy_<旧seq>_*）不再被接收
        seq++;
        cancelPendingRequests(null);
        cleanup();
    }

    /** 收尾资源（不改变 doneFired / 不回调）。 */
    private void cleanup() {
        handler.removeCallbacks(totalTimeout);
        for (SourceSlot slot : slots.values()) {
            handler.removeCallbacks(slot.timeout);
        }
        unregister();
        shutdownExecutor();
        tokenToSource.clear();
        slots.clear();
        queue.clear();
        active = 0;
    }

    /**
     * v3.1.19 N3：按 token 精确取消未完成的 OkGo 请求。
     * {@code SourceViewModel.getSearch(sourceKey, wd, token)} 已把 token 作为 OkGo tag，
     * 因此可以精确 cancelTag(token)；{@code slot == null} 表示取消本次所有在途 token。
     */
    private void cancelPendingRequests(SourceSlot slot) {
        try {
            if (slot == null) {
                for (String token : new ArrayList<>(tokenToSource.keySet())) {
                    OkGo.getInstance().cancelTag(token);
                }
            } else {
                for (String token : new ArrayList<>(slot.pending)) {
                    OkGo.getInstance().cancelTag(token);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 页面销毁：取消并释放引用。 */
    public void destroy() {
        cancel();
        callback = null;
        sourceViewModel = null;
        owner = null;
    }

    /** 宿主 Activity 是否仍然存活。 */
    private boolean ownerAlive() {
        return owner != null && !owner.isFinishing() && !owner.isDestroyed();
    }

    /** 是否仍在搜索（供外部诊断）。 */
    public boolean isRunning() {
        return running;
    }

    // ---------------- 源调度 ----------------

    private List<SourceBean> visibleSearchableSources() {
        List<SourceBean> out = new ArrayList<>();
        try {
            List<SourceBean> visible = SourceManager.getVisibleSources();
            if (visible == null) return out;
            for (SourceBean bean : visible) {
                if (bean == null) continue;
                if (TextUtils.isEmpty(bean.getKey())) continue;
                if (!bean.isSearchable()) continue;
                int type = bean.getType();
                // SourceViewModel.getSearch 只处理 0/1/3/4，其它类型直接回空结果，不发请求
                if (type != 0 && type != 1 && type != 3 && type != 4) continue;
                out.add(bean);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private void dispatch() {
        if (!running) return;
        while (active < MAX_CONCURRENCY && !queue.isEmpty()) {
            SourceBean bean = queue.remove(0);
            startSource(bean);
        }
    }

    private void startSource(final SourceBean bean) {
        final String key = bean.getKey();
        SourceSlot slot = new SourceSlot(key);
        List<String> words = SeasonTitle.variants(query, MAX_VARIANTS);
        if (words == null || words.isEmpty()) words = Collections.singletonList(query);
        for (int i = 0; i < words.size(); i++) {
            String token = "legacy_" + seq + "_" + i + "_" + key;
            slot.tokens.add(token);
            slot.pending.add(token);
            tokenToSource.put(token, key);
        }
        slots.put(key, slot);
        active++;
        handler.postDelayed(slot.timeout, SOURCE_TIMEOUT_MS);

        final List<String> searchWords = words;
        final List<String> tokens = new ArrayList<>(slot.tokens);
        // type=3 的爬虫 searchContent 为同步阻塞调用，统一放工作线程发起（不占主线程）
        ensureExecutor().execute(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < searchWords.size(); i++) {
                    if (!running) return;
                    try {
                        sourceViewModel.getSearch(key, searchWords.get(i), tokens.get(i));
                    } catch (Throwable ignored) {
                        // 该变体未发出：靠单源超时兜底结束
                    }
                }
            }
        });
    }

    // ---------------- 结果归集 ----------------

    /**
     * 只接收本次搜索的 token（{@code legacy_<seq>_<batch>_<sourceKey>}）对应的
     * {@link RefreshEvent#TYPE_SEARCH_RESULT}；其它来源的搜索事件（普通搜索页 / 详情页兜底搜索）一律忽略。
     */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onSearchResult(RefreshEvent event) {
        if (!running || doneFired || event == null || event.type != RefreshEvent.TYPE_SEARCH_RESULT) return;
        if (!ownerAlive()) {
            // 宿主页面已销毁：停止投递（迟到回调不再触及 UI）
            finish(true);
            return;
        }
        Object obj = event.obj;
        if (!(obj instanceof AbsXml)) return;
        AbsXml data = (AbsXml) obj;
        String token = data.searchToken;
        if (TextUtils.isEmpty(token) || !token.startsWith("legacy_")) return;
        String sourceKey = tokenToSource.remove(token);
        if (sourceKey == null) return;
        SourceSlot slot = slots.get(sourceKey);
        if (slot == null || slot.finished) return;
        collect(slot, data);
        slot.pending.remove(token);
        if (callback != null) callback.onItems(snapshot(slot), sourceKey, false);
        if (slot.pending.isEmpty()) finishSource(slot, false);
    }

    /**
     * v3.1.30：归集单个响应里的条目 —— 过滤 folder / 空 id；在去重与 20 条上限前做相关性守门：
     * <ul>
     *   <li>带季查询：沿用 {@link SeasonTitle#matches} 硬过滤（季号一致 + 基名一致，中文/阿拉伯数字等价）；</li>
     *   <li>不带季查询：{@code PinText.norm(v.name).contains(q)} 即放行（含「片名 主演:xxx」网盘混杂标题）；
     *       {@link #personQuery} 为真时额外放行 {@code actor}/{@code director} 归一包含 {@code q} 的条目。</li>
     * </ul>
     * 口径与 {@code TmdbSearchParser.scoreOf} 一致（全串归一包含，不分词、不拼音、不单字 OR），
     * 按 sourceKey|id 去重，单源最多 20 条。
     */
    private void collect(SourceSlot slot, AbsXml data) {
        if (data == null || data.movie == null || data.movie.videoList == null) return;
        boolean seasonQuery = SeasonTitle.queryHasSeason(query);
        String q = seasonQuery ? "" : PinText.norm(query);
        for (Movie.Video v : data.movie.videoList) {
            if (v == null) continue;
            if ("folder".equals(v.tag)) continue;
            if (TextUtils.isEmpty(v.id)) continue;
            if (seasonQuery) {
                if (!SeasonTitle.matches(query, v.name)) continue;
            } else if (!q.isEmpty()) {
                boolean hit = PinText.norm(v.name).contains(q);
                if (!hit && personQuery) {
                    hit = PinText.norm(v.actor).contains(q)
                            || PinText.norm(v.director).contains(q);
                }
                if (!hit) continue;
            }
            if (slot.items.size() >= MAX_ITEMS_PER_SOURCE) break;
            String key = slot.sourceKey + "|" + v.id;
            if (!slot.seen.add(key)) continue;
            if (TextUtils.isEmpty(v.sourceKey)) v.sourceKey = slot.sourceKey;
            slot.items.add(v);
        }
    }

    private static List<Movie.Video> snapshot(SourceSlot slot) {
        return new ArrayList<>(slot.items);
    }

    private void finishSource(SourceSlot slot, boolean timedOut) {
        if (!running || doneFired || slot == null || slot.finished) return;
        slot.finished = true;
        handler.removeCallbacks(slot.timeout);
        // v3.1.19 N3：该源结束（含单源超时）后精确取消它剩余在途请求
        cancelPendingRequests(slot);
        if (active > 0) active--;
        done++;
        for (String token : new ArrayList<>(slot.pending)) {
            tokenToSource.remove(token);
        }
        slot.pending.clear();
        if (callback != null) {
            callback.onItems(snapshot(slot), slot.sourceKey, true);
            callback.onProgress(done, total);
        }
        dispatch();
        if (done >= total && active <= 0) {
            finish(false);
        }
    }

    /**
     * v3.1.19 M3：结束本次搜索并<b>恰好回调一次</b> {@code onDone}（{@link #doneFired} 幂等）。
     * 早退（无源/无词/owner 无效/ViewModel 异常）、正常完成、总超时都走这里。
     */
    private void finish(boolean timedOut) {
        if (doneFired) {
            cleanup();
            return;
        }
        doneFired = true;
        running = false;
        cancelPendingRequests(null);
        cleanup();
        if (callback != null) callback.onDone(timedOut);
    }

    // ---------------- 基础设施 ----------------

    private void register() {
        if (registered) return;
        try {
            EventBus.getDefault().register(this);
            registered = true;
        } catch (Throwable th) {
            registered = false;
        }
    }

    private void unregister() {
        if (!registered) return;
        try {
            EventBus.getDefault().unregister(this);
        } catch (Throwable ignored) {
        }
        registered = false;
    }

    private ExecutorService ensureExecutor() {
        if (executor == null) {
            executor = Executors.newFixedThreadPool(MAX_CONCURRENCY);
        }
        return executor;
    }

    private void shutdownExecutor() {
        if (executor == null) return;
        try {
            executor.shutdownNow();
        } catch (Throwable ignored) {
        }
        executor = null;
    }
}
