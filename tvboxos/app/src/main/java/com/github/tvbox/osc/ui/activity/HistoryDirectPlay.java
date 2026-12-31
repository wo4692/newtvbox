package com.github.tvbox.osc.ui.activity;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.VodInfo;

/**
 * v3.1.33：历史「继续播放」直达原片源全屏起播。
 *
 * <p>历史条目本身已明确展示片名、海报与片源归属（{@code VodInfo} 含
 * {@code id/name/pic/sourceKey/playFlag/playIndex/canon*}，片源由
 * {@link com.github.tvbox.osc.api.ApiConfig#getSource(String)} 解析），是权威的原片源直连入口，
 * 不是待匹配线索：严禁退回简介页重新选源，严禁跨源 fallback 换源。</p>
 *
 * <p>历史记录（{@link com.github.tvbox.osc.cache.RoomDataManger#getAllVodRecord(int)}）不含
 * apiUrl 与进度毫秒；进度毫秒由 {@link com.github.tvbox.osc.ui.fragment.PlayFragment} 通过
 * {@link com.github.tvbox.osc.pin.meta.ProgressKey#build} 读取并自动续播。
 * 本类只组装 {@link DetailActivity} 的 intent 并启动，不写 {@code PinBindingStore}、
 * 不读取 {@code pin/health} 内存健康结果。</p>
 */
public final class HistoryDirectPlay {

    private static final String TAG = "HistoryDirectPlay";

    private HistoryDirectPlay() {
    }

    /**
     * v3.1.35：按条目自带 {@code sourceKey} 解析片源后直达原片源全屏起播。
     *
     * <p>历史页与「首页推荐=历史」卡片共用同一入口，避免调用方重复判源；
     * 内部仅做 {@link ApiConfig#getSource(String)} 解析，仍严格锁定原片源、
     * 绝不跨源 fallback。源失效或条目无效时由 {@link #tryResume} 提示并消费点击。</p>
     *
     * @param c 启动上下文（HistoryActivity 或 Fragment 的 mContext）
     * @param v 历史条目（完整 VodInfo 或首页卡片构造的最小 VodInfo）
     * @return true 表示本次点击已处理（已起播或已提示并消费）；false 仅表示异常导致启动失败
     */
    public static boolean resumeFromVod(Context c, VodInfo v) {
        SourceBean s = ApiConfig.get().getSource(v != null ? v.sourceKey : null);
        return tryResume(c, v, s);
    }

    /**
     * 处理历史条目点击：以原片源直达全屏起播；源失效或条目无效时提示并消费本次点击（留在历史页）。
     *
     * @param c 启动上下文（通常为 HistoryActivity）
     * @param v 历史条目
     * @param s 由 {@code ApiConfig.get().getSource(v.sourceKey)} 解析出的片源
     * @return true 表示本次点击已处理（已起播或已提示并消费）；false 仅表示异常导致启动失败
     */
    public static boolean tryResume(Context c, VodInfo v, SourceBean s) {
        if (c == null) return false;
        // 源失效 / 条目无效（含 msearch:）：提示并消费点击，绝不退回简介页重新选源
        if (v == null || s == null || TextUtils.isEmpty(v.id) || TextUtils.isEmpty(v.sourceKey)
                || v.id.startsWith("msearch:")) {
            Toast.makeText(c, "原片源已失效，请重新配置数据源", Toast.LENGTH_SHORT).show();
            return true;
        }

        Intent intent = new Intent(c, DetailActivity.class);
        intent.putExtra("id", v.id);
        intent.putExtra("sourceKey", v.sourceKey);
        intent.putExtra("title", v.name == null ? "" : v.name);
        intent.putExtra("picture", v.pic == null ? "" : v.pic);
        // v3.1.0 既有 autoPlay 桩：恢复生产方，跳过简介页直接全屏起播
        intent.putExtra(DetailActivity.EXTRA_AUTO_PLAY, true);
        // playFlag 可为空：DetailActivity.detailResult 会从 RoomDataManger 恢复历史线路，缺失取首线路
        intent.putExtra(DetailActivity.EXTRA_AUTO_PLAY_FLAG, v.playFlag == null ? "" : v.playFlag);
        intent.putExtra(DetailActivity.EXTRA_AUTO_PLAY_INDEX, Math.max(v.playIndex, 0));
        // 不进简介页停留态，使 DetailActivity 走 autoPlayNow && !stayDetail 的全屏分支
        intent.putExtra(DetailActivity.EXTRA_STAY_DETAIL, false);
        // 严格锁定原片源：禁止任何跨源 fallback / 自动换源
        intent.putExtra(DetailActivity.EXTRA_STRICT_ORIGINAL_SOURCE, true);
        // 透传历史 canon 锚点，保证 ProgressKey.build 与历史写入时的进度键一致
        intent.putExtra(DetailActivity.EXTRA_CANON_TMDB_ID, v.canonTmdbId);
        intent.putExtra(DetailActivity.EXTRA_CANON_YEAR, v.canonYear);
        intent.putExtra(DetailActivity.EXTRA_CANON_SEASON, v.canonSeason);
        intent.putExtra(DetailActivity.EXTRA_CANON_MEDIA_TYPE,
                v.canonMediaType == null ? "" : v.canonMediaType);

        if (!(c instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            c.startActivity(intent);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "start DetailActivity failed for source=" + v.sourceKey + ", id=" + v.id, e);
            Toast.makeText(c, "启动播放失败，请稍后重试", Toast.LENGTH_SHORT).show();
            return false;
        }
    }
}
