package com.github.tvbox.osc.pin.match;

import android.text.TextUtils;

import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.Observer;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cache.RoomDataManger;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.viewmodel.SourceViewModel;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * 点源即播的「播放预检」：复用既有链路 {@code getDetail → getPlay}，不改播放器。
 *
 * <ol>
 *   <li>{@code vm.getDetail} → 观察 {@code detailResult}（30s）→ {@code VodInfo.setVideo}</li>
 *   <li>线路/集数：优先 {@link RoomDataManger#getVodInfo} 的续播进度，否则首线路 + 第 1 集</li>
 *   <li>{@code vm.getPlay} → 观察 {@code playResult}：url 非空 → onReady；null/空 → onFail</li>
 * </ol>
 *
 * <p><b>审查 S2（粘性 LiveData 串号）</b>：{@code detailResult}/{@code playResult} 是 Activity 级
 * {@code MutableLiveData}，新观察者会立刻收到上一次的值。因此：</p>
 * <ul>
 *   <li>发起请求前在主线程把两个 LiveData 置空；</li>
 *   <li>{@code detailResult} 必须 {@code sourceKey} 严格等于当前片源，且 {@code videoList} 中
 *       存在 {@code entry.vodId}（源改写/置空 id 时退化为「仅一条返回 + 片名包含」）；</li>
 *   <li>{@code playResult} 用独有 {@code progressKey} 比对后端回填的 {@code proKey}（及 {@code key} = 请求 url）；</li>
 *   <li>错误 {@code msg} / 空 {@code videoList} 立即 fail，不等 30s 超时；</li>
 *   <li>{@link #check} 返回可取消的 {@link Session}，Activity {@code onDestroy} 时取消并清理超时。</li>
 * </ul>
 */
public final class PinPlayPreflight {

    public interface Callback {
        void onReady(String sourceKey, String vodId, String playFlag, int playIndex);

        void onFail(String reason);
    }

    private static final long DETAIL_TIMEOUT_MS = 30000L;
    private static final long PLAY_TIMEOUT_MS = 30000L;

    private PinPlayPreflight() {
    }

    /**
     * 发起一次预检。
     *
     * @return 可取消的 Session；参数异常时直接回调 onFail 并返回 null
     */
    public static Session check(LifecycleOwner owner, SourceViewModel vm, ChannelEntry entry, Callback cb) {
        if (owner == null || vm == null || entry == null || cb == null) {
            if (cb != null) cb.onFail("参数异常");
            return null;
        }
        if (TextUtils.isEmpty(entry.sourceKey) || TextUtils.isEmpty(entry.vodId)) {
            cb.onFail("片源信息不完整");
            return null;
        }
        if (ApiConfig.get().getSource(entry.sourceKey) == null) {
            cb.onFail("数据源已失效");
            return null;
        }
        Session session = new Session(owner, vm, entry, cb);
        session.start();
        return session;
    }

    /** 可取消句柄（审查 S2/I9：onDestroy 时取消，注销观察者并清理超时回调）。 */
    public static final class Session {
        private final LifecycleOwner owner;
        private final SourceViewModel vm;
        private final ChannelEntry entry;
        private final Callback cb;
        private boolean done;
        private boolean playArmed;
        private String progressKey = "";
        private String playUrl = "";
        private Observer<AbsXml> detailObserver;
        private Observer<JSONObject> playObserver;
        private Runnable detailTimeout;
        private Runnable playTimeout;

        Session(LifecycleOwner owner, SourceViewModel vm, ChannelEntry entry, Callback cb) {
            this.owner = owner;
            this.vm = vm;
            this.entry = entry;
            this.cb = cb;
        }

        void start() {
            // 清掉上一次残留值（必须在主线程）：避免 observe() 立刻回调旧结果造成假成功/假失败
            clearLiveData();
            detailObserver = new Observer<AbsXml>() {
                @Override
                public void onChanged(AbsXml data) {
                    onDetail(data);
                }
            };
            vm.detailResult.observe(owner, detailObserver);
            detailTimeout = new Runnable() {
                @Override
                public void run() {
                    fail("获取详情超时");
                }
            };
            PinConfig.MAIN.postDelayed(detailTimeout, DETAIL_TIMEOUT_MS);
            PinConfig.IO.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        vm.getDetail(entry.sourceKey, entry.vodId);
                    } catch (Throwable th) {
                        PinConfig.MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                fail("获取详情失败");
                            }
                        });
                    }
                }
            });
        }

        /** 取消预检：不回调、注销观察者、清理超时。 */
        public void cancel() {
            if (done) return;
            done = true;
            cleanup();
        }

        private void clearLiveData() {
            try {
                vm.detailResult.setValue(null);
            } catch (Throwable ignored) {
            }
            try {
                vm.playResult.setValue(null);
            } catch (Throwable ignored) {
            }
        }

        private void onDetail(AbsXml data) {
            if (done || data == null) return;
            // 归属校验：sourceKey 必须非空且等于当前片源
            if (TextUtils.isEmpty(data.sourceKey) || !TextUtils.equals(data.sourceKey, entry.sourceKey)) return;
            // 错误 msg 立即失败，不等 30s
            if (!TextUtils.isEmpty(data.msg) && !"数据列表".equals(data.msg)) {
                fail(data.msg);
                return;
            }
            if (data.movie == null || data.movie.videoList == null || data.movie.videoList.isEmpty()) {
                fail("该片源暂无详情");
                return;
            }
            List<Movie.Video> videos = data.movie.videoList;
            Movie.Video matched = null;
            for (Movie.Video v : videos) {
                if (v != null && TextUtils.equals(v.id, entry.vodId)) {
                    matched = v;
                    break;
                }
            }
            if (matched == null) {
                // 源改写/置空了 video.id（DetailActivity 也会强制把 id 覆盖为请求 vodId）：
                // 仅当"只返回 1 条 + 片名核对通过"时认同归属，其余一律视为旧响应忽略
                if (videos.size() != 1) return;
                Movie.Video only = videos.get(0);
                if (only == null) return;
                if (!nameCompatible(only.name)) return;
                matched = only;
            }
            cancelDetailTimeout();
            removeDetailObserver();
            VodInfo vodInfo = new VodInfo();
            Movie.Video video = matched;
            video.id = entry.vodId;
            if (TextUtils.isEmpty(video.name)) video.name = entry.vodName;
            if ((video.pic == null || video.pic.isEmpty()) && !TextUtils.isEmpty(entry.pic)) video.pic = entry.pic;
            vodInfo.setVideo(video);
            vodInfo.sourceKey = video.sourceKey;
            if (vodInfo.seriesMap == null || vodInfo.seriesMap.isEmpty()) {
                fail("该片源暂无可播剧集");
                return;
            }
            String flag = null;
            int index = 0;
            try {
                VodInfo record = RoomDataManger.getVodInfo(entry.sourceKey, entry.vodId);
                if (record != null) {
                    flag = record.playFlag;
                    index = Math.max(record.playIndex, 0);
                }
            } catch (Throwable ignored) {
            }
            if (TextUtils.isEmpty(flag) || !vodInfo.seriesMap.containsKey(flag)) {
                flag = vodInfo.seriesMap.keySet().iterator().next();
                index = 0;
            }
            List<VodInfo.VodSeries> series = vodInfo.seriesMap.get(flag);
            if (series == null || series.isEmpty()) {
                fail("该片源暂无可播剧集");
                return;
            }
            if (index < 0 || index >= series.size()) index = 0;
            VodInfo.VodSeries current = series.get(index);
            if (current == null || TextUtils.isEmpty(current.url)) {
                fail("播放地址为空");
                return;
            }
            requestPlay(flag, index, current);
        }

        /** 单条返回时的片名核对：双方都有片名时必须互含（归一化后），否则视为别的影片。 */
        private boolean nameCompatible(String returnedName) {
            String a = PinText.norm(entry.vodName);
            String b = PinText.norm(returnedName);
            if (a.isEmpty() || b.isEmpty()) return true;
            return a.contains(b) || b.contains(a);
        }

        private void requestPlay(final String flag, final int index, final VodInfo.VodSeries current) {
            progressKey = entry.sourceKey + "|" + entry.vodId + "|" + flag + "|" + index + "|" + current.name;
            playUrl = current.url == null ? "" : current.url;
            playArmed = false;
            // 清掉旧播放结果，再观察；observe 会同步回调当前值（null）→ 由 playArmed 屏蔽
            try {
                vm.playResult.setValue(null);
            } catch (Throwable ignored) {
            }
            playObserver = new Observer<JSONObject>() {
                @Override
                public void onChanged(JSONObject info) {
                    if (!playArmed) return;
                    onPlay(info, flag, index);
                }
            };
            vm.playResult.observe(owner, playObserver);
            playArmed = true;
            playTimeout = new Runnable() {
                @Override
                public void run() {
                    fail("获取播放地址超时");
                }
            };
            PinConfig.MAIN.postDelayed(playTimeout, PLAY_TIMEOUT_MS);
            PinConfig.IO.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        vm.getPlay(entry.sourceKey, flag, progressKey, current.url, "");
                    } catch (Throwable th) {
                        PinConfig.MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                fail("获取播放地址失败");
                            }
                        });
                    }
                }
            });
        }

        private void onPlay(JSONObject info, String flag, int index) {
            if (done) return;
            // 归属校验（不匹配时保持观察与超时，继续等当前请求的结果）
            if (info != null) {
                String proKey = info.optString("proKey", "");
                if (!TextUtils.isEmpty(proKey) && !TextUtils.equals(proKey, progressKey)) return;
                String key = info.optString("key", "");
                if (!TextUtils.isEmpty(key) && !TextUtils.isEmpty(playUrl) && !TextUtils.equals(key, playUrl)) return;
            }
            cancelPlayTimeout();
            removePlayObserver();
            if (info == null) {
                fail("无法解析播放地址");
                return;
            }
            String msg = info.optString("msg", "");
            if (!TextUtils.isEmpty(msg)) {
                fail(msg);
                return;
            }
            String url = extractUrl(info);
            if (TextUtils.isEmpty(url)) {
                fail("播放地址为空");
                return;
            }
            ok(flag, index);
        }

        private String extractUrl(JSONObject info) {
            Object raw = info.opt("url");
            if (raw == null) return "";
            if (raw instanceof JSONArray) {
                JSONArray array = (JSONArray) raw;
                for (int i = 0; i < array.length(); i++) {
                    String s = array.optString(i, "");
                    if (!TextUtils.isEmpty(s)) return s;
                }
                return "";
            }
            String s = String.valueOf(raw);
            if (s.startsWith("[")) {
                try {
                    JSONArray array = new JSONArray(s);
                    for (int i = 0; i < array.length(); i++) {
                        String v = array.optString(i, "");
                        if (!TextUtils.isEmpty(v)) return v;
                    }
                } catch (Throwable ignored) {
                }
                return "";
            }
            return "null".equals(s) ? "" : s;
        }

        private void fail(String reason) {
            if (done) return;
            done = true;
            cleanup();
            cb.onFail(TextUtils.isEmpty(reason) ? "无法播放" : reason);
        }

        private void ok(String flag, int index) {
            if (done) return;
            done = true;
            cleanup();
            cb.onReady(entry.sourceKey, entry.vodId, flag, index);
        }

        private void cleanup() {
            playArmed = false;
            cancelDetailTimeout();
            cancelPlayTimeout();
            removeDetailObserver();
            removePlayObserver();
        }

        private void cancelDetailTimeout() {
            if (detailTimeout != null) {
                PinConfig.MAIN.removeCallbacks(detailTimeout);
                detailTimeout = null;
            }
        }

        private void cancelPlayTimeout() {
            if (playTimeout != null) {
                PinConfig.MAIN.removeCallbacks(playTimeout);
                playTimeout = null;
            }
        }

        private void removeDetailObserver() {
            if (detailObserver != null) {
                try {
                    vm.detailResult.removeObserver(detailObserver);
                } catch (Throwable ignored) {
                }
                detailObserver = null;
            }
        }

        private void removePlayObserver() {
            if (playObserver != null) {
                try {
                    vm.playResult.removeObserver(playObserver);
                } catch (Throwable ignored) {
                }
                playObserver = null;
            }
        }
    }
}
