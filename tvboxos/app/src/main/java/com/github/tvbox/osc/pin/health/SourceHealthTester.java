package com.github.tvbox.osc.pin.health;

import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.lifecycle.Observer;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.match.ChannelEntry;
import com.github.tvbox.osc.viewmodel.SourceViewModel;

import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * v3.1.32 片源健康检测编排器（先测后入列，只标状态不拦用户）。
 *
 * <p>队列 + {@link Semaphore}(4) 并发 + 超时 + 取消 + 失败重试 1 次；
 * 走 {@link SourceViewModel} 的 health 旁路（{@code healthDetailResult} /
 * {@code healthPlayResult}，带 token 投递），与 {@code PlayFragment}/{@code DetailActivity}
 * 的 {@code detailResult}/{@code playResult} 完全隔离。</p>
 *
 * <p>v3.1.42 三态结论：{@link SourceHealth#OK}（可带直链测速档位）、
 * {@link SourceHealth#FAILED}（确凿死链）、{@link SourceHealth#UNVERIFIED}（未验证，保留原因）。
 * <b>三态均不隐藏片源</b>，仅用于排序与提示；只有 OK / 确凿 FAILED 写入进程内
 * {@link SourceHealthStore}，不落盘、不写绑定表、不写任何 URL。</p>
 */
public final class SourceHealthTester {

    public interface Callback {
        void onHealth(String key, SourceHealth h);
    }

    /** v3.1.40：队列排空（无排队、无在测）时回调一次（主线程派发）。 */
    public interface IdleCallback {
        void onIdle();
    }

    /** health 结果里携带请求 token 的字段（只用于旁路分发，不参与播放）。 */
    static final String TOKEN_FIELD = SourceViewModel.HEALTH_TOKEN_FIELD;

    /** 探测结果缓存键版本（升级判定口径时换版本即可让旧缓存失效）。 */
    private static final String KEY_VERSION = "v4";
    /** v3.1.40：直链测速并发上限（独立于探测并发，避免测速拖垮主队列）。 */
    private static final int MAX_SPEED_CONCURRENT = 2;

    private static final int MAX_CONCURRENT = 4;
    private static final long RETRY_GAP_MS = 800L;
    private static final int MAX_PROBE_ATTEMPT = 2;
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger(0);

    private final SourceViewModel vm;
    private final Handler main = PinConfig.MAIN;
    private final ArrayDeque<Task> queue = new ArrayDeque<Task>();
    private final HashMap<String, Task> running = new HashMap<String, Task>();
    /** token → 等待者（主线程投递、工作线程等待）。 */
    private final ConcurrentHashMap<String, Waiter<AbsXml>> detailWaiters =
            new ConcurrentHashMap<String, Waiter<AbsXml>>();
    private final ConcurrentHashMap<String, Waiter<JSONObject>> playWaiters =
            new ConcurrentHashMap<String, Waiter<JSONObject>>();
    private final Semaphore semaphore = new Semaphore(MAX_CONCURRENT, true);
    /** v3.1.40：直链测速独立信号量（最多 2 路并发测速）。 */
    private final Semaphore speedSemaphore = new Semaphore(MAX_SPEED_CONCURRENT, true);
    private final ExecutorService pool = Executors.newCachedThreadPool(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "pin-health-" + THREAD_SEQ.incrementAndGet());
            t.setDaemon(true);
            return t;
        }
    });
    private int permitsHeld;
    /** M3：取消标志跨线程读（工作线程会检查它），必须 volatile。 */
    private volatile boolean cancelled;
    private Observer<AbsXml> detailObserver;
    private Observer<JSONObject> playObserver;
    private final AtomicInteger tokenSeq = new AtomicInteger(0);
    private volatile IdleCallback idleCallback;
    private boolean idlePosted;

    public SourceHealthTester(SourceViewModel vm) {
        this.vm = vm;
    }

    /** v3.1.40：设置队列空闲回调（主线程调用）；用于「测完一轮后再排一次序」。 */
    public void setIdleCallback(IdleCallback cb) {
        this.idleCallback = cb;
    }

    // ---------------- 对外键 / 缓存 ----------------

    /** 条目身份键（右栏条目与回调分发用）。 */
    public static String entryKey(String sourceKey, String vodId) {
        return safe(sourceKey) + "|" + safe(vodId);
    }

    /** 探测结果缓存键：sourceKey|vodId|flag|episode|v1。 */
    public static String key(String sourceKey, String vodId, String flag, String episode) {
        return safe(sourceKey) + "|" + safe(vodId) + "|" + safe(flag) + "|" + safe(episode)
                + "|" + KEY_VERSION;
    }

    /** 命中进程内缓存（TTL 内）返回结果，否则 null；重测可忽略它强制重算。 */
    public static SourceHealth cached(String key) {
        return SourceHealthStore.get(key);
    }

    // ---------------- 生命周期 ----------------

    /** 主线程调用：注册 health 旁路观察者（只注册一次）。 */
    public void start() {
        if (vm == null || detailObserver != null || cancelled) return;
        detailObserver = new Observer<AbsXml>() {
            @Override
            public void onChanged(AbsXml data) {
                deliverDetail(data);
            }
        };
        playObserver = new Observer<JSONObject>() {
            @Override
            public void onChanged(JSONObject info) {
                deliverPlay(info);
            }
        };
        try {
            vm.healthDetailResult.observeForever(detailObserver);
            vm.healthPlayResult.observeForever(playObserver);
        } catch (Throwable ignored) {
        }
    }

    /** Activity onDestroy：取消全部在测任务并注销观察者。 */
    public void cancel() {
        cancelled = true;
        queue.clear();
        for (Task t : running.values()) {
            if (t != null) {
                t.cancelled = true;
                // M2：许可由 cancel() 统一归还，标记为已释放避免池线程后续重复释放
                t.permitReleased = true;
            }
        }
        running.clear();
        // M3：把尚未使用的 Semaphore 许可归还，避免取消后许可泄漏
        while (permitsHeld > 0) {
            permitsHeld--;
            semaphore.release();
        }
        for (Waiter<AbsXml> w : detailWaiters.values()) {
            if (w != null) w.deliver(null);
        }
        for (Waiter<JSONObject> w : playWaiters.values()) {
            if (w != null) w.deliver(null);
        }
        detailWaiters.clear();
        playWaiters.clear();
        try {
            pool.shutdownNow();
        } catch (Throwable ignored) {
        }
        try {
            if (vm != null && detailObserver != null) {
                vm.healthDetailResult.removeObserver(detailObserver);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (vm != null && playObserver != null) {
                vm.healthPlayResult.removeObserver(playObserver);
            }
        } catch (Throwable ignored) {
        }
        detailObserver = null;
        playObserver = null;
    }

    // ---------------- 入队 ----------------

    /** 可取消的单条检测会话。 */
    public final class Session {
        private final Task task;

        Session(Task task) {
            this.task = task;
        }

        public void cancel() {
            if (task != null) task.cancelled = true;
        }
    }

    /**
     * 入队一条检测。
     *
     * @param key    条目键（{@link #entryKey(String, String)}）
     * @param entry  右栏条目（用于 sourceKey/vodId/badge）
     * @param force  true = 忽略缓存 TTL 强制重算（重测入口）
     */
    public Session enqueue(final String key, final ChannelEntry entry, final boolean force, final Callback cb) {
        if (cancelled || TextUtils.isEmpty(key) || entry == null) return new Session(null);
        if (!force) {
            SourceHealth cached = SourceHealthStore.get(key);
            if (cached != null && cached.isSettled()) {
                final SourceHealth copy = cached.copy();
                if (cb != null) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!cancelled) cb.onHealth(key, copy);
                        }
                    });
                }
                return new Session(null);
            }
        }
        // 同一条目已在队列/在测 → 复用，避免重复打真实接口
        for (Task t : running.values()) {
            if (t != null && !t.cancelled && t.key.equals(key)) {
                if (cb != null) t.cb = cb;
                return new Session(t);
            }
        }
        for (Task t : queue) {
            if (t != null && !t.cancelled && t.key.equals(key)) {
                if (cb != null) t.cb = cb;
                return new Session(t);
            }
        }
        Task task = new Task(key, entry, cb);
        idlePosted = false;
        queue.addLast(task);
        pump();
        return new Session(task);
    }

    // ---------------- 调度 ----------------

    private void pump() {
        if (cancelled) return;
        while (!queue.isEmpty()) {
            Task t = queue.peekFirst();
            if (t.cancelled) {
                queue.removeFirst();
                continue;
            }
            if (!semaphore.tryAcquire()) break;
            queue.removeFirst();
            permitsHeld++;
            running.put(t.key, t);
            dispatch(t);
        }
    }

    private void dispatch(final Task t) {
        try {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    SourceHealth h = null;
                    try {
                        if (!t.cancelled) h = execute(t);
                    } catch (Throwable th) {
                        h = SourceHealth.unverified("检测异常", "", 0);
                    }
                    final SourceHealth result = h;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            complete(t, result);
                        }
                    });
                }
            });
        } catch (Throwable th) {
            complete(t, SourceHealth.unverified("检测启动失败", "", 0));
        }
    }

    private void complete(final Task t, final SourceHealth h) {
        // 只移除自己占的那一条，避免旧任务结束时把同 key 的新任务从在测表里抹掉
        running.remove(t.key, t);
        releaseTaskPermit(t);
        // S2：取消的任务（配置切换 / 重测抢占）绝不回写进程级缓存，
        // 避免旧配置结论污染新配置下相同 sourceKey|vodId 的健康判定
        if (!t.cancelled && !cancelled && h != null) {
            h.key = t.key;
            if (h.testedAt <= 0L) h.testedAt = System.currentTimeMillis();
            // v3.1.42：仅缓存 OK / 确凿死链；确凿失败只写单键，避免一次误判双键放大；UNVERIFIED 不缓存
            if (h.state == SourceHealth.OK) {
                SourceHealthStore.put(t.key, h);
                if (!TextUtils.isEmpty(t.resolvedKey)) SourceHealthStore.put(t.resolvedKey, h);
            } else if (h.state == SourceHealth.FAILED) {
                SourceHealthStore.put(t.key, h);
            }
            if (t.cb != null) t.cb.onHealth(t.key, h);
        }
        pump();
        notifyIdleIfNeeded();
    }

    /** v3.1.40：队列排空且无在测任务时，主线程回调一次空闲通知（同一空闲态只回调一次）。 */
    private void notifyIdleIfNeeded() {
        if (cancelled) return;
        if (!queue.isEmpty() || !running.isEmpty()) return;
        if (idlePosted) return;
        final IdleCallback cb = idleCallback;
        if (cb == null) return;
        idlePosted = true;
        main.post(new Runnable() {
            @Override
            public void run() {
                if (cancelled) return;
                if (!queue.isEmpty() || !running.isEmpty()) {
                    idlePosted = false;
                    return;
                }
                cb.onIdle();
            }
        });
    }

    /**
     * v3.1.40 M2：按任务归还主探测许可。
     *
     * <p>测速前会先释放主许可（{@link #releasePermitBeforeSpeed(Task)} 已把
     * {@code t.permitReleased} 置 true），{@code complete()} 再调用本方法时按标记跳过，
     * 保证不泄漏、不双释；取消后（{@link #cancel()}）由取消路径统一归还。</p>
     */
    private void releaseTaskPermit(Task t) {
        if (cancelled) {
            if (t != null) t.permitReleased = true;
            return;
        }
        if (t != null) {
            if (t.permitReleased) return;
            t.permitReleased = true;
        }
        if (permitsHeld > 0) {
            permitsHeld--;
            semaphore.release();
        }
    }

    // ---------------- 单条检测 ----------------

    private SourceHealth execute(final Task t) {
        long begin = SystemClock.elapsedRealtime();
        ChannelEntry entry = t.entry;
        SourceBean bean = null;
        try {
            bean = ApiConfig.get().getSource(entry.sourceKey);
        } catch (Throwable ignored) {
        }
        if (bean == null) return SourceHealth.unverified("数据源已失效", "", elapsed(begin));

        PlayPathResolver.Resolved r = PlayPathResolver.resolve(new PathChannel(t), entry);
        if (r == null) return null; // v3.1.40：被取消 → 不入库、不回调
        t.resolvedKey = r.cacheKey;
        if (!r.needProbe) {
            SourceHealth h;
            if (r.state == SourceHealth.OK) {
                h = SourceHealth.ok(r.playKind, elapsed(begin));
            } else if (r.state == SourceHealth.FAILED) {
                h = SourceHealth.failed(r.reason, r.playKind, elapsed(begin));
            } else {
                h = SourceHealth.unverified(r.reason, r.playKind, elapsed(begin));
            }
            h.detailSoft = r.detailSoft == null ? "" : r.detailSoft;
            h.noteHint = r.note == null ? "" : r.note;
            return h;
        }

        // 直链：只在拿到 url+header 之后才探测
        HealthProbe.ProbeResult pr = null;
        for (int i = 0; i < MAX_PROBE_ATTEMPT; i++) {
            if (t.cancelled || cancelled) return null;
            if (i > 0) sleep(RETRY_GAP_MS);
            pr = HealthProbe.probe(r.url, r.header, r.m3u8);
            if (pr == null) {
                pr = new HealthProbe.ProbeResult();
                pr.reason = "探测失败";
                break;
            }
            if (pr.verdict == HealthProbe.OK) break;
            // v3.1.42：仅未验证类（鉴权/IO/DNS/SSL/超时/读超时）给 1 次 800ms 快速重试；
            // 确凿死链（404/410/空 body/HTML/JSON/失效文本/非有效 m3u8）不重试
            boolean worthRetry = pr.verdict == HealthProbe.UNVERIFIED
                    && (pr.authDenied || pr.ioError || pr.timeout || pr.readError);
            if (!worthRetry) break;
        }
        int latency = elapsed(begin);
        if (pr == null) return SourceHealth.unverified("探测失败", r.playKind, latency);
        if (pr.verdict != HealthProbe.OK) {
            String reason = TextUtils.isEmpty(pr.reason) ? "未验证" : pr.reason;
            // 仅 HealthProbe.FAILED（确凿死链）标 FAILED，其余一律 UNVERIFIED 不缓存
            return pr.verdict == HealthProbe.FAILED
                    ? SourceHealth.failed(reason, r.playKind, latency)
                    : SourceHealth.unverified(reason, r.playKind, latency);
        }
        // OK：直链测速（独立 Semaphore(2) 并发，测速失败不影响可用性判定）
        int speedKBps = 0;
        int speedTier = SourceHealth.TIER_NONE;
        if ("direct".equals(r.playKind)) {
            // v3.1.40 M2：等测速信号量之前先归还主探测许可，避免测速等待占着主并发（4 路 → 测速不再拖队列）
            releasePermitBeforeSpeed(t);
            HealthProbe.SpeedResult sr = measureSpeed(t, r);
            if (sr != null) {
                speedKBps = sr.speedKBps;
                speedTier = sr.tier;
            }
        }
        SourceHealth ok = SourceHealth.ok(r.playKind, latency, speedKBps, speedTier);
        ok.detailSoft = r.detailSoft == null ? "" : r.detailSoft;
        ok.noteHint = r.note == null ? "" : r.note;
        return ok;
    }

    /**
     * v3.1.40 M2：在主线程归还本任务占用的主探测许可（{@code t.permitReleased} 置 true），
     * 之后 {@code complete()} 不再重复归还；同时 pump() 让排队任务立刻补位。
     */
    private void releasePermitBeforeSpeed(final Task t) {
        if (t == null || cancelled || t.permitReleased) return;
        main.post(new Runnable() {
            @Override
            public void run() {
                if (cancelled) return;
                releaseTaskPermit(t);
                pump();
            }
        });
    }

    /** v3.1.40：直链测速（独立信号量限流，取消时直接放弃）。 */
    private HealthProbe.SpeedResult measureSpeed(Task t, PlayPathResolver.Resolved r) {
        boolean acquired = false;
        try {
            if (t.cancelled || cancelled) return null;
            if (!speedSemaphore.tryAcquire(3, TimeUnit.SECONDS)) return null;
            acquired = true;
            if (t.cancelled || cancelled) return null;
            return HealthProbe.speedProbe(r.url, r.header, r.m3u8);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Throwable th) {
            return null;
        } finally {
            if (acquired) speedSemaphore.release();
        }
    }

    // ---------------- health 旁路调用（阻塞等待） ----------------

    private final class PathChannel implements PlayPathResolver.Channel {
        private final Task task;

        PathChannel(Task task) {
            this.task = task;
        }

        @Override
        public AbsXml detail(String sourceKey, String vodId, long timeoutMs) throws Exception {
            String token = nextToken();
            Waiter<AbsXml> w = new Waiter<AbsXml>();
            detailWaiters.put(token, w);
            try {
                if (task.cancelled || cancelled) throw new InterruptedException("cancelled");
                long deadline = SystemClock.elapsedRealtime() + Math.max(1L, timeoutMs);
                vm.getHealthDetail(sourceKey, vodId, token);
                if (!await(w, deadline)) {
                    throw new TimeoutException("detail timeout");
                }
                if (task.cancelled || cancelled) throw new InterruptedException("cancelled");
                AbsXml data = w.value;
                // S2：结果类型放在 AbsXml.msg 的保留前缀里（@hk:timeout|io|empty），
                // 只有 empty 才算「明确空数据」，timeout/io 一律抛给上层判 UNVERIFIED。
                String kind = takeKind(data);
                if (SourceViewModel.HK_TIMEOUT.equals(kind)) {
                    throw new TimeoutException("detail inner timeout");
                }
                if (SourceViewModel.HK_IO.equals(kind)) {
                    throw new java.io.IOException("detail io error");
                }
                return data;
            } finally {
                detailWaiters.remove(token);
            }
        }

        @Override
        public JSONObject play(String sourceKey, String flag, String url, long timeoutMs) throws Exception {
            String token = nextToken();
            Waiter<JSONObject> w = new Waiter<JSONObject>();
            playWaiters.put(token, w);
            try {
                if (task.cancelled || cancelled) throw new InterruptedException("cancelled");
                long deadline = SystemClock.elapsedRealtime() + Math.max(1L, timeoutMs);
                vm.getHealthPlay(sourceKey, flag, url, token);
                if (!await(w, deadline)) {
                    throw new TimeoutException("play timeout");
                }
                if (task.cancelled || cancelled) throw new InterruptedException("cancelled");
                JSONObject info = w.value;
                // S2：play 结果类型在 JSON 字段 _hk 里（ok | timeout | io | empty）
                String kind = info == null ? SourceViewModel.HK_EMPTY
                        : info.optString(SourceViewModel.HEALTH_KIND_FIELD, SourceViewModel.HK_OK);
                if (SourceViewModel.HK_TIMEOUT.equals(kind)) {
                    throw new TimeoutException("play inner timeout");
                }
                if (SourceViewModel.HK_IO.equals(kind)) {
                    throw new java.io.IOException("play io error");
                }
                return info;
            } finally {
                playWaiters.remove(token);
            }
        }
    }

    /**
     * S2：取出 detail 结果的类型并清掉保留前缀（避免 {@code @hk:empty} 被当成片源错误文案展示）。
     * 没有前缀时返回 {@code ok}（正常结果）。
     */
    private static String takeKind(AbsXml data) {
        if (data == null || TextUtils.isEmpty(data.msg)) return SourceViewModel.HK_OK;
        if (!data.msg.startsWith(SourceViewModel.HEALTH_KIND_PREFIX)) return SourceViewModel.HK_OK;
        String kind = data.msg.substring(SourceViewModel.HEALTH_KIND_PREFIX.length()).trim();
        data.msg = "";
        return kind;
    }

    /**
     * 等待某次 health 投递（带截止时间）。
     *
     * <p>VM 的 health 旁路对 spider 源是「同步阻塞」的（就地执行），因此 deadline 要在调用前算；
     * 结果经主线程 {@code setValue} 回来后还需要一次主线程调度，故最低保留 1.2s 宽限，
     * 避免「刚拿到结果就被判超时」。</p>
     */
    private static boolean await(Waiter<?> w, long deadline) throws InterruptedException {
        long remain = deadline - SystemClock.elapsedRealtime();
        if (remain < 1200L) remain = 1200L;
        return w.latch.await(remain, TimeUnit.MILLISECONDS);
    }

    private String nextToken() {
        return "hc:" + tokenSeq.incrementAndGet();
    }

    /** 主线程：healthDetailResult 投递（按 AbsXml.searchToken 分发，绝不与 detailResult 串号）。 */
    private void deliverDetail(AbsXml data) {
        if (cancelled || data == null) return;
        String token = data.searchToken == null ? "" : data.searchToken;
        if (token.isEmpty()) return;
        Waiter<AbsXml> w = detailWaiters.get(token);
        if (w != null) w.deliver(data);
    }

    /** 主线程：healthPlayResult 投递（按 JSONObject 里的 _ht 分发）。 */
    private void deliverPlay(JSONObject info) {
        if (cancelled || info == null) return;
        String token = info.optString(TOKEN_FIELD, "");
        if (token.isEmpty()) return;
        Waiter<JSONObject> w = playWaiters.get(token);
        if (w != null) w.deliver(info);
    }

    private static final class Waiter<T> {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile T value;
        volatile boolean delivered;

        void deliver(T v) {
            if (delivered) return;
            value = v;
            delivered = true;
            latch.countDown();
        }
    }

    private static final class Task {
        final String key;
        final ChannelEntry entry;
        volatile Callback cb;
        volatile boolean cancelled;
        volatile String resolvedKey = "";
        /** v3.1.40 M2：本任务占用的主探测许可是否已归还（主线程读写，避免重复释放）。 */
        volatile boolean permitReleased;

        Task(String key, ChannelEntry entry, Callback cb) {
            this.key = key;
            this.entry = entry;
            this.cb = cb;
        }
    }

    private static int elapsed(long begin) {
        long d = SystemClock.elapsedRealtime() - begin;
        if (d < 0L) return 0;
        return d > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) d;
    }

    private static void sleep(long ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
