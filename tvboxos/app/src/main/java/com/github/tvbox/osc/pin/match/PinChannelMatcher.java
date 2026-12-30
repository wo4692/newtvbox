package com.github.tvbox.osc.pin.match;

import android.text.TextUtils;

import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.Observer;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.meta.WorkMeta;
import com.github.tvbox.osc.util.SearchHelper;
import com.github.tvbox.osc.util.SeasonTitle;
import com.github.tvbox.osc.util.SourceManager;
import com.github.tvbox.osc.viewmodel.SourceViewModel;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * v3.1.2 右栏全量频道片源匹配。
 *
 * <p>候选源 = {@link SourceManager#getVisibleSources()}（排除「不常用频道」）；每源依次尝试最多 3 个分词
 * （title + splitWords + titleOrig），空结果换下一分词，超时/异常重试 1 次；5 并发、单源 12s、
 * 总时限 45s。命中后由 {@link PinTitleMatch#pickTop} 放宽匹配取 top1，每源只入右栏一条。</p>
 *
 * <p>Token = {@code pin:<batch>:<key>:<wordIndex>:<retry>}，Session 用 {@code activeToken} 严格比对，
 * 杜绝慢分词/旧重试串号；保留 {@link Session#cancel()} 与代际隔离。</p>
 *
 * <p>线程模型（审查 I2）：状态只在主线程读写；每次 Session 独享一个可增长的 daemon 缓存线程池，
 * 由 {@link Semaphore} 限制 5 并发；超时/取消/结束时 {@code shutdownNow()} 回收，
 * 卡死的 CSP 阻塞调用不会永久耗尽进程级线程池。</p>
 */
public final class PinChannelMatcher {

    public interface Callback {
        void onChannel(ChannelEntry entry);

        /** matched/total 均含 seed，与右栏条目口径一致。 */
        void onProgress(int matched, int total, boolean timedOut, boolean failed);

        /** failureReason 为空表示无异常；timedOut=true 表示超时或 45s 硬上限。 */
        void onDone(boolean timedOut, String failureReason);
    }

    private static final int MAX_CONCURRENT = 5;
    private static final long SOURCE_TIMEOUT_MS = 12000L;
    private static final long MAX_TOTAL_MS = 45000L;
    private static final int MAX_WORDS_PER_SOURCE = 3;
    private static final int MAX_RETRY = 1;
    private static final String TOKEN_PREFIX = "pin:";
    private static final AtomicInteger BATCH_SEQ = new AtomicInteger(0);
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger(0);

    private PinChannelMatcher() {
    }

    private static ExecutorService newSearchPool() {
        return Executors.newCachedThreadPool(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "pin-match-" + THREAD_SEQ.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
    }

    /**
     * 开始一次右栏匹配。
     *
     * @return 可取消的 Session；无候选源/无片名时直接回调 onDone 并返回 null
     */
    public static Session match(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta,
                                String seedSourceKey, String seedVodId, String seedVodName, Callback cb) {
        if (vm == null || owner == null || cb == null) {
            if (cb != null) cb.onDone(false, null);
            return null;
        }
        String title = meta == null ? "" : (TextUtils.isEmpty(meta.title) ? meta.titleOrig : meta.title);
        List<SourceBean> visible = SourceManager.getVisibleSources();
        int total = visible == null ? 0 : visible.size();

        // 1) seed 源置顶（仅当该源未被标记为「不常用频道」；审查 Q9）
        int matched = 0;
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
                seed.note = "带入片源";
                matched = 1;
                cb.onChannel(seed);
                cb.onProgress(matched, total, false, false);
            }
        }

        // R2：seed 不在可见源时 matched 可能为 1，保证 total >= matched，杜绝 2/1 类进度
        if (total < matched) total = matched;

        // 2) 可见源候选（排除 seed）
        ArrayList<String> queue = new ArrayList<String>();
        if (visible != null) {
            for (SourceBean bean : visible) {
                if (bean == null) continue;
                String key = bean.getKey();
                if (TextUtils.isEmpty(key)) continue;
                if (!TextUtils.isEmpty(seedSourceKey) && seedSourceKey.equals(key)) continue;
                if (!queue.contains(key)) queue.add(key);
            }
        }
        if (queue.isEmpty() || TextUtils.isEmpty(title)) {
            if (matched == 0) cb.onProgress(0, total, false, false);
            cb.onDone(false, null);
            return null;
        }
        ArrayList<String> words = buildWords(title, meta == null ? "" : meta.titleOrig);
        Session session = new Session(owner, vm, meta, title, words, queue, total, matched, cb);
        session.start();
        return session;
    }

    private static ArrayList<String> buildWords(String title, String titleOrig) {
        ArrayList<String> words = new ArrayList<String>();
        // v3.1.18：带季片名先用 SeasonTitle 变体展开（原词、基名），保证「原词优先、基名其次」；
        // 无季片名行为与现状一致。总量仍受 MAX_WORDS_PER_SOURCE 截断。
        if (SeasonTitle.queryHasSeason(title)) {
            List<String> variants = SeasonTitle.variants(title, 2);
            for (String v : variants) {
                addWord(words, v);
            }
        } else {
            addWord(words, title);
        }
        List<String> split = SearchHelper.splitWords(title);
        if (split != null) {
            for (String w : split) {
                if (w != null && PinText.norm(w).length() >= 2) addWord(words, w);
            }
        }
        if (!TextUtils.isEmpty(titleOrig)) addWord(words, titleOrig);
        if (words.isEmpty()) words.add(title);
        while (words.size() > MAX_WORDS_PER_SOURCE) words.remove(words.size() - 1);
        return words;
    }

    private static void addWord(ArrayList<String> words, String raw) {
        String s = PinText.safe(raw);
        if (s.isEmpty()) return;
        String norm = PinText.norm(s);
        for (String existing : words) {
            if (norm.equals(PinText.norm(existing))) return;
        }
        words.add(s);
    }

    /** 可取消的匹配会话（审查 S3）。 */
    public static final class Session {
        private static final class SourceTask {
            final String key;
            final int wordIndex;
            final int retry;

            SourceTask(String key, int wordIndex, int retry) {
                this.key = key;
                this.wordIndex = wordIndex;
                this.retry = retry;
            }
        }

        private final LifecycleOwner owner;
        private final SourceViewModel vm;
        private final WorkMeta meta;
        private final ArrayList<String> words;
        /** v3.1.18：原始匹配片名（可能带季号），用于季号严格校验；无季时行为与现状一致。 */
        private final String matchTitle;
        private final ArrayDeque<SourceTask> queue;
        private final Callback cb;
        private final int total;
        private final int batch;
        private final Semaphore semaphore = new Semaphore(MAX_CONCURRENT, true);
        private final ExecutorService pool = newSearchPool();
        private final LinkedHashMap<String, SourceTask> running = new LinkedHashMap<String, SourceTask>();
        private final HashMap<String, Runnable> timeouts = new HashMap<String, Runnable>();
        private final HashMap<String, String> activeToken = new HashMap<String, String>();
        private int permitsHeld;
        private int matched;
        private boolean anyTimeout;
        private String lastFailure = "";
        private volatile boolean finished;
        private Runnable deadline;
        private Observer<AbsXml> observer;

        Session(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta, String matchTitle,
                ArrayList<String> words, ArrayList<String> queue, int total, int initialMatched,
                Callback cb) {
            this.owner = owner;
            this.vm = vm;
            this.meta = meta;
            this.matchTitle = matchTitle == null ? "" : matchTitle;
            this.words = words;
            this.queue = new ArrayDeque<SourceTask>();
            for (String key : queue) this.queue.addLast(new SourceTask(key, 0, 0));
            this.total = total;
            this.matched = initialMatched;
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
            deadline = new Runnable() {
                @Override
                public void run() {
                    abort();
                }
            };
            PinConfig.MAIN.postDelayed(deadline, MAX_TOTAL_MS);
            pump();
        }

        /** 取消：清理超时/observer/队列/线程池，置完成，<b>不</b>回调 onDone。 */
        public void cancel() {
            if (finished) return;
            finished = true;
            cleanup();
        }

        private void onResult(AbsXml data) {
            if (finished || data == null || data.searchToken == null) return;
            String token = data.searchToken;
            ParsedToken parsed = parseToken(token);
            if (parsed == null || parsed.batch != batch) return;
            String expected = activeToken.get(parsed.key);
            if (expected == null || !expected.equals(token)) return;
            SourceTask task = running.remove(parsed.key);
            if (task == null) return;
            releasePermit();
            Runnable timeout = timeouts.remove(parsed.key);
            if (timeout != null) PinConfig.MAIN.removeCallbacks(timeout);
            activeToken.remove(parsed.key);

            if (task.wordIndex < 0 || task.wordIndex >= words.size()) {
                completeSource(task);
                return;
            }
            String word = words.get(task.wordIndex);
            // v3.1.18：原片名带季号时，用原片名（带季）做季号严格校验——
            // 即使用基名词搜到各季条目，也按原季号筛选；无季时仍以当前分词作为匹配词。
            String matchQuery = SeasonTitle.queryHasSeason(matchTitle) ? matchTitle : word;
            Movie.Video best = PinTitleMatch.pickTop(
                    data.movie == null ? null : data.movie.videoList, matchQuery,
                    meta == null ? 0 : meta.year, meta == null ? "" : meta.workType,
                    meta != null && meta.season > 0);
            if (best != null) {
                ChannelEntry entry = buildEntry(parsed.key, best);
                if (entry != null && !finished) {
                    matched++;
                    cb.onChannel(entry);
                    cb.onProgress(matched, safeTotal(), anyTimeout, !TextUtils.isEmpty(lastFailure));
                    pump();
                    return;
                }
            }
            // 空结果/无合格匹配：换下一个分词（不耗 retry）
            completeSource(task);
        }

        /** 当前分词结束且未命中：按 wordIndex 推进下一分词（不耗 retry）。 */
        private void completeSource(SourceTask task) {
            if (task.wordIndex >= 0 && task.wordIndex + 1 < words.size()) {
                queue.addLast(new SourceTask(task.key, task.wordIndex + 1, 0));
            }
            pump();
        }

        private void onTimeoutOrFail(final SourceTask task, final String token,
                                     final String reason, final boolean isTimeout) {
            if (finished) return;
            String expected = activeToken.get(task.key);
            if (expected == null || !expected.equals(token)) return;
            if (running.remove(task.key) == null) return;
            releasePermit();
            Runnable timeout = timeouts.remove(task.key);
            if (timeout != null) PinConfig.MAIN.removeCallbacks(timeout);
            activeToken.remove(task.key);
            if (isTimeout) anyTimeout = true;
            else lastFailure = reason;
            if (task.retry < MAX_RETRY && task.wordIndex >= 0 && task.wordIndex < words.size()) {
                queue.addLast(new SourceTask(task.key, task.wordIndex, task.retry + 1));
            }
            pump();
        }

        private void pump() {
            if (finished) return;
            while (running.size() < MAX_CONCURRENT && !queue.isEmpty()) {
                dispatch(queue.removeFirst());
            }
            if (running.isEmpty() && queue.isEmpty()) finish();
        }

        private void dispatch(final SourceTask task) {
            final String key = task.key;
            final int wordIndex = task.wordIndex;
            if (wordIndex < 0 || wordIndex >= words.size()) return;
            if (!semaphore.tryAcquire()) return;
            permitsHeld++;
            final String word = words.get(wordIndex);
            final String token = TOKEN_PREFIX + batch + ":" + key + ":" + wordIndex + ":" + task.retry;
            running.put(key, task);
            activeToken.put(key, token);
            Runnable timeout = new Runnable() {
                @Override
                public void run() {
                    onTimeoutOrFail(task, token, "", true);
                }
            };
            timeouts.put(key, timeout);
            PinConfig.MAIN.postDelayed(timeout, SOURCE_TIMEOUT_MS);
            try {
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (finished) return;
                        try {
                            vm.getDetailFallbackSearch(key, word, token);
                        } catch (Throwable th) {
                            final String reason = classifyFailure(th);
                            final boolean isTimeout = "timeout".equals(reason);
                            PinConfig.MAIN.post(new Runnable() {
                                @Override
                                public void run() {
                                    onTimeoutOrFail(task, token, isTimeout ? "" : reason, isTimeout);
                                }
                            });
                        }
                    }
                });
            } catch (Throwable th) {
                // 线程池拒绝/创建线程失败时立即释放并发许可并重试或结束
                onTimeoutOrFail(task, token, classifyFailure(th), false);
            }
        }

        /** 45s 硬上限：清理后回调 onDone(true, "")，之后不再回调 onChannel。 */
        private void abort() {
            if (finished) return;
            finished = true;
            cleanup();
            cb.onProgress(matched, safeTotal(), true, false);
            cb.onDone(true, "");
        }

        private void finish() {
            if (finished) return;
            finished = true;
            cleanup();
            cb.onProgress(matched, safeTotal(), anyTimeout, !TextUtils.isEmpty(lastFailure));
            cb.onDone(anyTimeout, anyTimeout ? "" : lastFailure);
        }

        private int safeTotal() {
            return Math.max(matched, total);
        }

        private void releasePermit() {
            if (permitsHeld > 0) {
                permitsHeld--;
                semaphore.release();
            }
        }

        private void cleanup() {
            if (deadline != null) PinConfig.MAIN.removeCallbacks(deadline);
            deadline = null;
            for (Runnable r : timeouts.values()) {
                if (r != null) PinConfig.MAIN.removeCallbacks(r);
            }
            timeouts.clear();
            running.clear();
            activeToken.clear();
            queue.clear();
            while (permitsHeld > 0) releasePermit();
            pool.shutdownNow();
            try {
                if (observer != null) vm.detailFallbackSearchResult.removeObserver(observer);
            } catch (Throwable ignored) {
            }
            observer = null;
        }
    }

    /** I8：按异常类型区分超时 / 网络 / HTTP / 解析错误，避免一律误报「响应超时」。 */
    private static String classifyFailure(Throwable th) {
        if (th == null) return "网络异常";
        String msg = th.getMessage() == null ? "" : th.getMessage().toLowerCase(java.util.Locale.ROOT);
        if (th instanceof java.util.concurrent.TimeoutException
                || th instanceof java.net.SocketTimeoutException
                || msg.contains("timeout") || msg.contains("超时")) return "timeout";
        if (th instanceof IOException || msg.contains("connect") || msg.contains("网络")) return "网络异常";
        if (th instanceof org.json.JSONException || msg.contains("parse") || msg.contains("xml")
                || msg.contains("json")) return "数据解析异常";
        if (msg.contains("http") || msg.contains("404") || msg.contains("500")) return "服务响应异常";
        return "网络异常";
    }

    /** 解析 {@code pin:<batch>:<key>:<wordIndex>:<retry>}（key 允许含冒号）。 */
    private static ParsedToken parseToken(String token) {
        if (token == null || !token.startsWith(TOKEN_PREFIX)) return null;
        String rest = token.substring(TOKEN_PREFIX.length());
        int sep = rest.indexOf(':');
        if (sep <= 0) return null;
        int batchNo;
        try {
            batchNo = Integer.parseInt(rest.substring(0, sep));
        } catch (Throwable th) {
            return null;
        }
        String tail = rest.substring(sep + 1);
        int retrySep = tail.lastIndexOf(':');
        if (retrySep <= 0) return null;
        int wordSep = tail.substring(0, retrySep).lastIndexOf(':');
        if (wordSep <= 0) return null;
        try {
            int wordIndex = Integer.parseInt(tail.substring(wordSep + 1, retrySep));
            int retry = Integer.parseInt(tail.substring(retrySep + 1));
            if (wordIndex < 0 || retry < 0) return null;
            return new ParsedToken(batchNo, tail.substring(0, wordSep), wordIndex, retry);
        } catch (Throwable th) {
            return null;
        }
    }

    private static final class ParsedToken {
        final int batch;
        final String key;
        final int wordIndex;
        final int retry;

        ParsedToken(int batch, String key, int wordIndex, int retry) {
            this.batch = batch;
            this.key = key;
            this.wordIndex = wordIndex;
            this.retry = retry;
        }
    }

    private static ChannelEntry buildEntry(String sourceKey, Movie.Video best) {
        if (best == null || TextUtils.isEmpty(best.id)) return null;
        SourceBean bean = ApiConfig.get().getSource(sourceKey);
        ChannelEntry entry = new ChannelEntry();
        entry.sourceKey = sourceKey;
        entry.sourceName = bean == null ? sourceKey : bean.getName();
        entry.badge = SourceManager.badge(bean);
        entry.vodId = best.id;
        entry.vodName = best.name == null ? "" : best.name;
        entry.note = best.note == null ? "" : best.note;
        entry.pic = best.pic == null ? "" : best.pic;
        entry.year = best.year;
        entry.seed = false;
        return entry;
    }
}
