package com.github.tvbox.osc.ui.unlock;

import android.view.View;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.ui.activity.HomeActivity;
import com.github.tvbox.osc.ui.fragment.ModelSettingFragment;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

import java.util.Collection;

/**
 * 配置入口可见性策略（v3.1.50 起已撤销隐藏机制）。
 *
 * <p>隐藏配置机制及 8 连击解锁已无条件撤销：配置页与全部配置相关选项无条件可见，
 * 无需隐藏入口或连击解锁；收藏 / 历史 / 直播入口常驻。该类及方法签名仅因既有调用方保留，
 * 所有状态位与持久标记均不再影响可见性。</p>
 *
 * <p>用户主动偏好 {@link HawkConfig#HOME_MODE}（自有片单 / 站源主页）仍独立持久化保存，
 * 与本类完全无关。</p>
 */
public final class HiddenEntryPolicy {

    /** 整行容器：无条件 VISIBLE（隐藏策略已撤销）。 */
    private static final int[] SETTING_ROWS = {
            R.id.rowHomeMode, R.id.rowHomeApi, R.id.rowSourceManage, R.id.rowFilter,
            R.id.rowPlay, R.id.rowDanmu, R.id.rowRender,
            R.id.rowWallpaper, R.id.rowCacheLeft
    };

    /** 受控叶子入口：无条件 VISIBLE；由 ModelSettingFragment.applyApiRowMode 等继续管理。 */
    private static final int[] SETTING_LEAVES = {
            R.id.llApi, R.id.llApiRightGroup, R.id.llNewTvboxEntry,
            R.id.llHomeMode, R.id.llHomeApi, R.id.tvHomeLive, R.id.llSourceManage,
            R.id.llHomeRec, R.id.llHomeRecStyle, R.id.llSearchView,
            R.id.llPlay, R.id.llMediaCodec, R.id.m3u8Ad,
            R.id.danmuOpen, R.id.danmuApi, R.id.llRender,
            R.id.autoSwitchLine, R.id.llDns,
            R.id.showPreview, R.id.llIjkCachePlay, R.id.llDebug,
            R.id.llWp, R.id.llWpRecovery, R.id.llScale, R.id.llBackup
    };

    /** 可见后由 ModelSettingFragment 独立管理的行，applySetting 不直接改其可见性。 */
    private static final int[] SETTING_MANAGED = {
            R.id.llApi, R.id.llApiRightGroup, R.id.llNewTvboxEntry, R.id.llDebug
    };

    private static volatile boolean sUnlocked = false;
    private static volatile boolean sRestored = false;
    private static volatile boolean sRestoredLoaded = false;

    private HiddenEntryPolicy() {
    }

    /** @deprecated 隐藏策略已撤销，仅保留方法签名兼容既有调用方。 */
    @Deprecated
    public static boolean isUnlocked() {
        return sUnlocked;
    }

    /** @deprecated 隐藏策略已撤销，仅保留方法签名兼容既有调用方。 */
    @Deprecated
    public static boolean isRestored() {
        if (sRestored || sRestoredLoaded) return sRestored;
        synchronized (HiddenEntryPolicy.class) {
            if (sRestored || sRestoredLoaded) return sRestored;
            try {
                sRestored = Hawk.get(HawkConfig.API_CONFIGURED_ONCE, false);
            } catch (Throwable ignored) {
                sRestored = false;
            }
            sRestoredLoaded = true;
            return sRestored;
        }
    }

    /** 隐藏配置机制已撤销：配置页与全部选项无条件可见，无需隐藏入口或连击解锁。 */
    public static boolean isVisible() {
        return true;
    }

    /** @deprecated 隐藏策略已撤销，保留签名兼容既有调用方，不再影响可见性。 */
    @Deprecated
    public static void initFromStorage() {
        if (isRestored()) return;
        boolean hasConfig = hasNonEmptyText(HawkConfig.API_URL)
                || hasNonEmptyText(HawkConfig.LIVE_API_URL)
                || hasNonEmptyList(HawkConfig.API_HISTORY)
                || hasNonEmptyList(HawkConfig.LIVE_API_HISTORY)
                || hasNonEmptyList(HawkConfig.API_LINE_LIST);
        if (hasConfig) {
            markApiConfigured();
        }
    }

    /** @deprecated 隐藏策略已撤销，保留签名兼容既有调用方，不再影响可见性。 */
    @Deprecated
    public static void markApiConfigured() {
        try {
            Hawk.put(HawkConfig.API_CONFIGURED_ONCE, true);
        } catch (Throwable ignored) {
            // 写异常仅进程内生效，当前会话仍保持展开
        }
        synchronized (HiddenEntryPolicy.class) {
            sRestored = true;
            sRestoredLoaded = true;
        }
    }

    private static boolean hasNonEmptyText(String key) {
        try {
            String value = Hawk.get(key, "");
            return value != null && !value.trim().isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasNonEmptyList(String key) {
        try {
            Object value = Hawk.get(key);
            if (!(value instanceof Collection)) return false;
            for (Object item : (Collection<?>) value) {
                if (item instanceof String) {
                    if (!((String) item).trim().isEmpty()) return true;
                } else if (item != null) {
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** @deprecated 隐藏策略已撤销，保留签名兼容既有调用方，不再影响可见性。 */
    @Deprecated
    public static void unlock() {
        sUnlocked = true;
    }

    /** @deprecated 隐藏策略已撤销，保留签名兼容既有调用方，已无副作用。 */
    @Deprecated
    public static void reset() {
        sUnlocked = false;
    }

    /** 首页状态对齐：无条件走基线可见态。 */
    public static void applyHome(HomeActivity activity) {
        if (activity == null) return;
        activity.applyHiddenHomeState();
    }

    /** 设置页无条件恢复全部行与叶子入口；isManaged 跳过逻辑保留，由所属 Fragment 自行管理。 */
    public static void applySetting(ModelSettingFragment fragment) {
        if (fragment == null) return;
        for (int id : SETTING_ROWS) {
            View v = fragment.findViewById(id);
            if (v != null) v.setVisibility(View.VISIBLE);
        }
        for (int id : SETTING_LEAVES) {
            View v = fragment.findViewById(id);
            if (v == null) continue;
            if (isManaged(id)) continue;
            v.setVisibility(View.VISIBLE);
        }
    }

    private static boolean isManaged(int id) {
        for (int managed : SETTING_MANAGED) {
            if (managed == id) return true;
        }
        return false;
    }
}
