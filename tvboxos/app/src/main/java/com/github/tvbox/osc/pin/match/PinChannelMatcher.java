package com.github.tvbox.osc.pin.match;

import android.text.TextUtils;

import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.Observer;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.util.FilterEngine;
import com.github.tvbox.osc.util.SearchHelper;
import com.github.tvbox.osc.util.SourceManager;
import com.github.tvbox.osc.viewmodel.SourceViewModel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 右栏多频道片源匹配。
 *
 * <p>候选源 = {@link SourceManager#getVisibleSources()}（排除「不常用频道」，<b>不</b>与搜索勾选源取交集，
 * 也不给 {@code isSearchable() == false} 的可见源特殊待遇）；每源用
 * {@link SearchHelper#splitWords(String)} 得到一个检索词（词表轮转），调用 {@code getDetailFallbackSearch}，
 * 观察 {@code detailFallbackSearchResult} 按 {@code pin:<batch>:<sourceKey>} 路由，打分取 top1。</p>
 *
 * <p>并发：最多 {@link #MAX_CONCURRENT} 个源同时检索，每源 8s 超时；依赖 getDetailFallbackSearch
 * 自身结果回投后立即补位。seed 源（收藏/历史/首页进入时已绑定的源）在<b>未被隐藏</b>时置顶
 * （审查 Q9：不常用频道一律不显示，seed 也不例外）。</p>
 *
 * <p>线程模型：状态只在主线程读写（LiveData 观察者与超时都在主线程）；
 * {@code getDetailFallbackSearch} 对 CSP 源是同步阻塞调用，统一丢到独立线程池
 * {@link #SEARCH_POOL}（与片库/TMDB 的 {@link PinConfig#IO} 隔离）。</p>
 *
 * <p>生命周期（审查 S3）：{@link #match} 返回可取消的 {@link Session}；Activity 重新匹配前先取消旧
 * Session，{@code onDestroy} 也要取消，取消时不回调 onDone。</p>
 */
public final class PinChannelMatcher {

    public interface Callback {
        void onChannel(ChannelEntry entry);

        void onDone();
    }

    private static final int MAX_CONCURRENT = 4;
    private static final long SOURCE_TIMEOUT_MS = 8000L;
    private static final String TOKEN_PREFIX = "pin:";
    private static final AtomicInteger BATCH_SEQ = new AtomicInteger(0);
    /**
     * 独立线程池：CSP(type=3) 源的 searchContent 是同步阻塞调用，
     * 必须与片库/TMDB 的 {@link PinConfig#IO} 隔离，避免互相饿死。
     */
    private static final java.util.concurrent.ExecutorService SEARCH_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(MAX_CONCURRENT);

    private PinChannelMatcher() {
    }

    /**
     * 开始一次右栏匹配。
     *
     * @return 可取消的 Session；无候选源/无片名时直接回调 onDone 并返回 null
     */
    public static Session match(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta,
                                String seedSourceKey, String seedVodId, String seedVodName, Callback cb) {
        if (vm == null || owner == null || cb == null) {
            if (cb != null) cb.onDone();
            return null;
        }
        String title = meta == null ? "" : (TextUtils.isEmpty(meta.title) ? meta.titleOrig : meta.title);

        // 1) seed 源置顶（仅当该源未被标记为「不常用频道」；审查 Q9）
        boolean seedVisible = false;
        if (!TextUtils.isEmpty(seedSourceKey) && !TextUtils.isEmpty(seedVodId)) {
            try {
                seedVisible = !SourceManager.isHidden(seedSourceKey);
            } catch (Throwable th) {
                seedVisible = true;
            }
            if (seedVisible) {
                ChannelEntry seed = new ChannelEntry();
                seed.sourceKey = seedSourceKey;
                seed.vodId = seedVodId;
                seed.vodName = TextUtils.isEmpty(seedVodName) ? title : seedVodName;
                seed.pic = meta == null ? "" : meta.poster;
                seed.year = meta == null ? 0 : meta.year;
                SourceBean bean = ApiConfig.get().getSource(seedSourceKey);
                seed.sourceName = bean == null ? seedSourceKey : bean.getName();
                seed.badge = SourceManager.badge(bean);
                seed.seed = true;
                seed.note = "已绑定片源";
                cb.onChannel(seed);
            }
        }

        // 2) 可见源候选
        ArrayList<String> queue = new ArrayList<>();
        List<SourceBean> visible = SourceManager.getVisibleSources();
        for (SourceBean bean : visible) {
            if (bean == null) continue;
            String key = bean.getKey();
            if (TextUtils.isEmpty(key)) continue;
            if (!TextUtils.isEmpty(seedSourceKey) && seedSourceKey.equals(key)) continue;
            if (!queue.contains(key)) queue.add(key);
        }
        if (queue.isEmpty() || TextUtils.isEmpty(title)) {
            cb.onDone();
            return null;
        }
        List<String> words = SearchHelper.splitWords(title);
        if (words.isEmpty()) words.add(title);

        Session session = new Session(owner, vm, meta, words, queue, cb);
        session.start();
        return session;
    }

    /** 可取消的匹配会话（审查 S3）。 */
    public static final class Session {
        private final LifecycleOwner owner;
        private final SourceViewModel vm;
        private final WorkMeta meta;
        private final List<String> words;
        private final ArrayList<String> queue;
        private final Callback cb;
        private final LinkedHashSet<String> running = new LinkedHashSet<>();
        private final HashMap<String, Runnable> timeouts = new HashMap<>();
        private final int batch;
        /** 已派发的检索计数，用于确定性地在词表内轮转（审查 G3）。 */
        private int dispatched;
        private volatile boolean finished;
        private Observer<AbsXml> observer;

        Session(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta, List<String> words,
                ArrayList<String> queue, Callback cb) {
            this.owner = owner;
            this.vm = vm;
            this.meta = meta;
            this.words = words;
            this.queue = queue;
            this.cb = cb;
            this.batch = BATCH_SEQ.incrementAndGet();
        }

        void start() {
            observer = new Observer<AbsXml>() {
                @Override
                public void onChanged(AbsXml data) {
                    onResult(data);
                }
            };
            vm.detailFallbackSearchResult.observe(owner, observer);
            pump();
        }

        /** 取消：清理超时/observer/队列，置完成，<b>不</b>回调 onDone。 */
        public void cancel() {
            if (finished) return;
            finished = true;
            for (Runnable r : timeouts.values()) {
                if (r != null) PinConfig.MAIN.removeCallbacks(r);
            }
            timeouts.clear();
            running.clear();
            queue.clear();
            try {
                if (observer != null) vm.detailFallbackSearchResult.removeObserver(observer);
            } catch (Throwable ignored) {
            }
            observer = null;
        }

        private void onResult(AbsXml data) {
            if (finished || data == null) return;
            String token = data.searchToken;
            if (token == null || !token.startsWith(TOKEN_PREFIX)) return;
            String rest = token.substring(TOKEN_PREFIX.length());
            int sep = rest.indexOf(':');
            if (sep <= 0) return;
            int batchNo;
            try {
                batchNo = Integer.parseInt(rest.substring(0, sep));
            } catch (Throwable th) {
                return;
            }
            if (batchNo != batch) return;
            String key = rest.substring(sep + 1);
            if (!running.remove(key)) return;
            Runnable timeout = timeouts.remove(key);
            if (timeout != null) PinConfig.MAIN.removeCallbacks(timeout);
            ChannelEntry entry = buildEntry(key, data, meta);
            if (entry != null && !finished) cb.onChannel(entry);
            pump();
        }

        private void pump() {
            if (finished) return;
            while (running.size() < MAX_CONCURRENT && !queue.isEmpty()) {
                final String key = queue.remove(0);
                running.add(key);
                final String token = TOKEN_PREFIX + batch + ":" + key;
                final String word = words.get(dispatched % words.size());
                dispatched++;
                Runnable timeout = new Runnable() {
                    @Override
                    public void run() {
                        if (finished) return;
                        if (!running.remove(key)) return;
                        timeouts.remove(key);
                        pump();
                    }
                };
                timeouts.put(key, timeout);
                PinConfig.MAIN.postDelayed(timeout, SOURCE_TIMEOUT_MS);
                SEARCH_POOL.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (finished) return;
                        try {
                            vm.getDetailFallbackSearch(key, word, token);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
            if (running.isEmpty() && queue.isEmpty()) finish();
        }

        private void finish() {
            if (finished) return;
            finished = true;
            for (Runnable r : timeouts.values()) {
                if (r != null) PinConfig.MAIN.removeCallbacks(r);
            }
            timeouts.clear();
            try {
                if (observer != null) vm.detailFallbackSearchResult.removeObserver(observer);
            } catch (Throwable ignored) {
            }
            observer = null;
            cb.onDone();
        }
    }

    private static ChannelEntry buildEntry(String sourceKey, AbsXml data, WorkMeta meta) {
        if (data == null || data.movie == null || data.movie.videoList == null) return null;
        List<Movie.Video> videos = data.movie.videoList;
        if (videos.isEmpty()) return null;
        // 审查 I5：匹配用的片名需回退 titleOrig（与 match() 入口保持一致）
        String title = meta == null ? "" : (TextUtils.isEmpty(meta.title) ? meta.titleOrig : meta.title);
        Movie.Video best = pickTop(videos, title, meta == null ? 0 : meta.year);
        if (best == null) return null;
        SourceBean bean = ApiConfig.get().getSource(sourceKey);
        ChannelEntry entry = new ChannelEntry();
        entry.sourceKey = sourceKey;
        entry.sourceName = bean == null ? sourceKey : bean.getName();
        entry.badge = SourceManager.badge(bean);
        entry.vodId = best.id == null ? "" : best.id;
        entry.vodName = best.name == null ? "" : best.name;
        entry.note = best.note == null ? "" : best.note;
        entry.pic = best.pic == null ? "" : best.pic;
        entry.year = best.year;
        entry.seed = false;
        if (TextUtils.isEmpty(entry.vodId)) return null;
        return entry;
    }

    /** 严格片名匹配 + 年份 ±1 加权后取 top1。 */
    private static Movie.Video pickTop(List<Movie.Video> videos, String title, int year) {
        List<Movie.Video> sorted = SearchHelper.sortSearchResults(videos, title);
        Movie.Video best = null;
        int bestScore = -1;
        for (Movie.Video v : sorted) {
            if (v == null) continue;
            if ("folder".equals(v.tag)) continue;
            if (TextUtils.isEmpty(v.id)) continue;
            if (!FilterEngine.strictTitleMatch(title, v.name)) continue;
            int score = 1;
            if (year > 0 && v.year > 0) {
                int diff = Math.abs(v.year - year);
                if (diff == 0) score += 3;
                else if (diff <= 1) score += 1;
                else score -= 1;
            }
            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        return best;
    }
}
