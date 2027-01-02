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
import java.util.HashSet;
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
    /** v3.1.26：年份作为追加检索词时需额外 1 个名额，不挤占常规片名分词。 */
    private static final int MAX_WORDS_WITH_YEAR = 4;
    private static final int MAX_GRAY_CANDIDATES = 3;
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

    /** v3.1.26：本机绑定表直连片源（命中时跳过该源搜索，直接入右栏）。 */
    public static final class BoundPick {
        public String sourceKey = "";
        public String vodId = "";
        public String vodName = "";
        public int year;
        public boolean bound = true;
    }

    /**
     * 开始一次右栏匹配。
     *
     * @return 可取消的 Session；无候选源/无片名时直接回调 onDone 并返回 null
     */
    public static Session match(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta,
                                String seedSourceKey, String seedVodId, String seedVodName, Callback cb) {
        return match(owner, vm, meta, seedSourceKey, seedVodId, seedVodName, null, cb);
    }

    /** v3.1.26：支持绑定表直连的匹配重载。 */
    public static Session match(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta,
                                String seedSourceKey, String seedVodId, String seedVodName,
                                BoundPick boundPick, Callback cb) {
        return match(owner, vm, meta, seedSourceKey, seedVodId, seedVodName, 0, boundPick, cb);
    }

    /** v3.1.26 S4/M4：支持带入源实际年份与绑定表直连的匹配重载。 */
    public static Session match(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta,
                                String seedSourceKey, String seedVodId, String seedVodName,
                                int seedYear, BoundPick boundPick, Callback cb) {
        return match(owner, vm, meta, seedSourceKey, seedVodId, seedVodName, seedYear, boundPick, 0, cb);
    }

    /**
     * 当前季软导向匹配重载：非电影且 {@code guideSeason>0} 时启用 SeasonGuide 三层分级，
     * 跳过 seed / version / binding 直连（H7），用「基名+第N季」→「基名」检索。
     */
    public static Session match(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta,
                                String seedSourceKey, String seedVodId, String seedVodName,
                                int seedYear, BoundPick boundPick, int guideSeason, Callback cb) {
        if (vm == null || owner == null || cb == null) {
            if (cb != null) cb.onDone(false, null);
            return null;
        }
        String title = meta == null ? "" : (TextUtils.isEmpty(meta.title) ? meta.titleOrig : meta.title);
        // H7：导向态（非电影且 guideSeason>0）跳过 seed / version / binding 直连，
        // 带季入口选季后同样按当前季重新导向，右栏不再锁死入口季
        boolean guided = meta != null && !meta.isMovie() && guideSeason > 0;
        List<SourceBean> visible = SourceManager.getVisibleSources();
        int total = visible == null ? 0 : visible.size();

        int matched = 0;
        boolean boundVisible = false;
        if (!guided && boundPick != null && !TextUtils.isEmpty(boundPick.sourceKey)
                && !TextUtils.isEmpty(boundPick.vodId)) {
            try {
                boundVisible = !SourceManager.isHidden(boundPick.sourceKey);
            } catch (Throwable th) {
                boundVisible = true;
            }
            if (boundVisible) {
                String boundName = TextUtils.isEmpty(boundPick.vodName)
                        ? (meta == null ? "" : meta.title) : boundPick.vodName;
                ChannelEntry bound = buildEntry(boundPick.sourceKey, boundPick.vodId,
                        boundName, "", "", boundPick.year,
                        PinTitleMatch.CONF_HIGH, true);
                if (bound != null) {
                    matched++;
                    cb.onChannel(bound);
                    cb.onProgress(matched, Math.max(total, matched), false, false);
                }
            }
        }

        // 1) seed 源置顶（仅当该源未被标记为「不常用频道」；审查 Q9；导向态跳过）
        boolean seedVisible = false;
        if (!guided && !TextUtils.isEmpty(seedSourceKey) && !TextUtils.isEmpty(seedVodId)) {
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
                // v3.1.26 M4：带入源实际年份优先，不可得时保留 meta.year；与 vodYear 显示口径一致
                int actualSeedYear = seedYear > 0 ? seedYear : (meta == null ? 0 : meta.year);
                seed.year = actualSeedYear;
                seed.vodYear = actualSeedYear;
                SourceBean bean = ApiConfig.get().getSource(seedSourceKey);
                seed.sourceName = bean == null ? seedSourceKey : bean.getName();
                seed.badge = SourceManager.badge(bean);
                seed.seed = true;
                seed.note = "带入片源";
                // v3.1.26 S3：seed / boundPick 均按增量计数，避免 boundPick 命中时被 seed 覆写为 1
                matched++;
                cb.onChannel(seed);
                cb.onProgress(matched, Math.max(total, matched), false, false);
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
                if (!guided && !TextUtils.isEmpty(seedSourceKey) && seedSourceKey.equals(key)) continue;
                if (!guided && boundVisible && boundPick != null && boundPick.sourceKey.equals(key)) continue;
                if (!queue.contains(key)) queue.add(key);
            }
        }
        if (queue.isEmpty() || TextUtils.isEmpty(title)) {
            if (matched == 0) cb.onProgress(0, total, false, false);
            cb.onDone(false, null);
            return null;
        }
        ArrayList<String> words = guided
                ? buildGuidedWords(title, meta == null ? "" : meta.titleOrig, guideSeason)
                : buildWords(title, meta == null ? "" : meta.titleOrig, meta == null ? 0 : meta.year);
        Session session = new Session(owner, vm, meta, title, words, queue, total, matched,
                guided, guideSeason, title, cb);
        session.start();
        return session;
    }

    /** 导向态分词：「基名+第N季」→「基名」，不追加节目首播年份词（H5 老剧 S24 召回）。 */
    private static ArrayList<String> buildGuidedWords(String baseName, String titleOrig, int guideSeason) {
        ArrayList<String> words = new ArrayList<String>();
        addWord(words, baseName + " 第" + guideSeason + "季");
        addWord(words, baseName);
        List<String> split = SearchHelper.splitWords(baseName);
        if (split != null) {
            for (String w : split) {
                if (w != null && PinText.norm(w).length() >= 2) addWord(words, w);
            }
        }
        if (!TextUtils.isEmpty(titleOrig)) addWord(words, titleOrig);
        while (words.size() > MAX_WORDS_PER_SOURCE) words.remove(words.size() - 1);
        return words;
    }

    private static ArrayList<String> buildWords(String title, String titleOrig, int year) {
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
        // v3.1.26 M3：年份词仅作为最后一词且仅 year>0 时追加；前几词命中即 pump() 不换词，
        // 不增加并发上限，仅用于召回被片名分词淹没的旧版/新版，不参与片名打分（S2）
        if (year > 0) addWord(words, String.valueOf(year));
        if (words.isEmpty()) words.add(title);
        int maxWords = year > 0 ? MAX_WORDS_WITH_YEAR : MAX_WORDS_PER_SOURCE;
        while (words.size() > maxWords) words.remove(words.size() - 1);
        return words;
    }

    /** v3.1.26 S2：整词为 4 位年份 1900~2099，仅用于召回，不得单独决定匹配。 */
    private static boolean isYearWord(String word) {
        if (word == null) return false;
        String s = word.trim();
        if (s.length() != 4) return false;
        for (int i = 0; i < 4; i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        int year;
        try {
            year = Integer.parseInt(s);
        } catch (Throwable ignored) {
            return false;
        }
        return year >= 1900 && year <= 2099;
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
        /** 当前季软导向：true 时用 SeasonGuide.rankGuided 三层分级替代年份硬门槛。 */
        private final boolean guided;
        private final int guideSeason;
        private final String baseName;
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
        /** 导向态每源 L1/L3 已入列标记，跨分词合并时保证每源 ≤1 L1 + ≤1 L3。 */
        private final HashSet<String> guidedL1Sources = new HashSet<String>();
        private final HashSet<String> guidedL3Sources = new HashSet<String>();
        private int permitsHeld;
        private int matched;
        private boolean anyTimeout;
        private String lastFailure = "";
        private volatile boolean finished;
        private Runnable deadline;
        private Observer<AbsXml> observer;

        Session(LifecycleOwner owner, SourceViewModel vm, WorkMeta meta, String matchTitle,
                ArrayList<String> words, ArrayList<String> queue, int total, int initialMatched,
                boolean guided, int guideSeason, String baseName, Callback cb) {
            this.owner = owner;
            this.vm = vm;
            this.meta = meta;
            this.matchTitle = matchTitle == null ? "" : matchTitle;
            this.guided = guided;
            this.guideSeason = guideSeason;
            this.baseName = baseName == null ? "" : baseName;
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
            // v3.1.18：原片名带季号时，用原片名（带季）做季号严格校验；
            // v3.1.26 S2：纯年份词仅用于召回，不得单独定匹配，回退完整 matchTitle 打分。
            String matchQuery = SeasonTitle.queryHasSeason(matchTitle) || isYearWord(word)
                    ? matchTitle : word;
            boolean hasSeasonMeta = meta != null && meta.season > 0;
            List<ChannelEntry> entries;
            boolean guidedHasL1 = false;
            if (guided) {
                entries = selectGuidedEntries(parsed.key, SeasonGuide.rankGuided(
                        data.movie == null ? null : data.movie.videoList,
                        baseName, guideSeason, meta == null ? "" : meta.workType));
                for (ChannelEntry e : entries) {
                    if (e.guideTier == SeasonGuide.TIER_L1) guidedHasL1 = true;
                }
            } else {
                List<PinTitleMatch.Candidate> ranked = PinTitleMatch.rankCandidates(
                        data.movie == null ? null : data.movie.videoList, matchQuery,
                        meta == null ? 0 : meta.year, meta == null ? "" : meta.workType,
                        hasSeasonMeta);
                entries = selectEntries(parsed.key, ranked,
                        hasSeasonMeta || SeasonTitle.queryHasSeason(matchQuery));
            }
            if (!entries.isEmpty()) {
                for (ChannelEntry entry : entries) {
                    if (finished) break;
                    matched++;
                    cb.onChannel(entry);
                    cb.onProgress(matched, safeTotal(), anyTimeout, !TextUtils.isEmpty(lastFailure));
                }
                // P0 #4：导向态仅 L1 命中才停词；仅 L3 命中时继续推进后续分词，
                // 避免首词 L3 截断而错过「基名+第N季」或后续词中的 L1 准确源
                if (guided && !guidedHasL1) {
                    completeSource(task);
                } else {
                    pump();
                }
                return;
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

        /** v3.1.26 M2：total 为可见频道总数，灰区并列时 matched 可大于 total，不得让 total 虚高。 */
        private int safeTotal() {
            return total;
        }

        /** 导向态每源最多 1 条 L1 + 1 条 L3（跨分词合并去重，L1 排最前，L3 标「未分季」）。 */
        private List<ChannelEntry> selectGuidedEntries(String sourceKey,
                                                       List<SeasonGuide.Guided> ranked) {
            ArrayList<ChannelEntry> out = new ArrayList<ChannelEntry>();
            if (ranked == null || ranked.isEmpty()) return out;
            HashSet<String> seen = new HashSet<String>();
            ChannelEntry l1 = null;
            ChannelEntry l3 = null;
            for (SeasonGuide.Guided g : ranked) {
                if (g == null || g.video == null || TextUtils.isEmpty(g.video.id)) continue;
                if (!seen.add(g.video.id)) continue;
                if (g.tier == SeasonGuide.TIER_L1 && l1 == null
                        && !guidedL1Sources.contains(sourceKey)) {
                    l1 = buildGuidedEntry(sourceKey, g);
                    if (l1 != null) guidedL1Sources.add(sourceKey);
                } else if (g.tier == SeasonGuide.TIER_L3 && l3 == null
                        && !guidedL3Sources.contains(sourceKey)) {
                    l3 = buildGuidedEntry(sourceKey, g);
                    if (l3 != null) guidedL3Sources.add(sourceKey);
                }
                if (l1 != null && l3 != null) break;
            }
            if (l1 != null) out.add(l1);
            if (l3 != null) out.add(l3);
            return out;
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

    private static ChannelEntry buildGuidedEntry(String sourceKey, SeasonGuide.Guided g) {
        ChannelEntry e = buildEntry(sourceKey, g.video, g.confidence);
        if (e != null) {
            e.guideTier = g.tier;
            e.guideTag = g.tag();
        }
        return e;
    }

    /**
     * v3.1.26：HIGH/MEDIUM 且唯一时照旧取 top1；GRAY（年份未知 / 同源多版本）时
     * 同源最多并列 {@link #MAX_GRAY_CANDIDATES} 条，优先覆盖不同年份，避免静默选错翻拍版。
     */
    private static List<ChannelEntry> selectEntries(String sourceKey,
                                                    List<PinTitleMatch.Candidate> ranked,
                                                    boolean seasonGuard) {
        ArrayList<ChannelEntry> out = new ArrayList<ChannelEntry>();
        if (ranked == null || ranked.isEmpty()) return out;
        HashSet<String> seen = new HashSet<String>();
        ArrayList<PinTitleMatch.Candidate> unique = new ArrayList<PinTitleMatch.Candidate>();
        for (PinTitleMatch.Candidate c : ranked) {
            if (c == null || c.video == null || TextUtils.isEmpty(c.video.id)) continue;
            if (seen.add(c.video.id)) unique.add(c);
        }
        if (unique.isEmpty()) return out;
        if (seasonGuard) {
            ChannelEntry e = buildEntry(sourceKey, unique.get(0).video, unique.get(0).confidence);
            if (e != null) out.add(e);
            return out;
        }
        boolean gray = false;
        HashSet<Integer> confidentYears = new HashSet<Integer>();
        for (PinTitleMatch.Candidate c : unique) {
            if (c.confidence == PinTitleMatch.CONF_GRAY) gray = true;
            else if (c.year() > 0) confidentYears.add(c.year());
        }
        if (confidentYears.size() > 1) gray = true; // 同源多版本 → 灰区并列
        if (!gray) {
            ChannelEntry e = buildEntry(sourceKey, unique.get(0).video, unique.get(0).confidence);
            if (e != null) out.add(e);
            return out;
        }
        ArrayList<PinTitleMatch.Candidate> picked = new ArrayList<PinTitleMatch.Candidate>();
        HashSet<Integer> pickedYears = new HashSet<Integer>();
        for (PinTitleMatch.Candidate c : unique) {
            if (picked.size() >= MAX_GRAY_CANDIDATES) break;
            if (c.year() > 0 && !pickedYears.add(c.year())) continue;
            picked.add(c);
        }
        for (PinTitleMatch.Candidate c : unique) {
            if (picked.size() >= MAX_GRAY_CANDIDATES) break;
            if (!picked.contains(c)) picked.add(c);
        }
        for (PinTitleMatch.Candidate c : picked) {
            ChannelEntry e = buildEntry(sourceKey, c.video, c.confidence);
            if (e != null) out.add(e);
        }
        return out;
    }

    private static ChannelEntry buildEntry(String sourceKey, Movie.Video best, int confidence) {
        if (best == null || TextUtils.isEmpty(best.id)) return null;
        return buildEntry(sourceKey, best.id, best.name, best.note, best.pic,
                best.year, confidence, false);
    }

    private static ChannelEntry buildEntry(String sourceKey, String vodId, String vodName,
                                           String note, String pic, int year,
                                           int confidence, boolean bound) {
        if (TextUtils.isEmpty(vodId)) return null;
        SourceBean bean = ApiConfig.get().getSource(sourceKey);
        ChannelEntry entry = new ChannelEntry();
        entry.sourceKey = sourceKey;
        entry.sourceName = bean == null ? sourceKey : bean.getName();
        entry.badge = SourceManager.badge(bean);
        entry.vodId = vodId;
        entry.vodName = vodName == null ? "" : vodName;
        entry.note = note == null ? "" : note;
        entry.pic = pic == null ? "" : pic;
        entry.year = year;
        entry.vodYear = year;
        entry.confidence = confidence;
        entry.bound = bound;
        entry.seed = false;
        return entry;
    }
}
