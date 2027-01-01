package com.github.tvbox.osc.ui.unlock;

import android.view.View;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.ui.activity.HomeActivity;
import com.github.tvbox.osc.ui.fragment.ModelSettingFragment;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

import java.util.Collection;

/**
 * 播放 / 配置相关入口隐藏策略（仅隐藏前几行播放相关选项，不是配置隐藏）。
 *
 * <p>正确口径：只要当前 {@link HawkConfig#API_URL} 非空、配置历史非空，或曾在配置页手动输入过接口
 *（含直播接口），任一满足即写入持久标记 {@link HawkConfig#API_CONFIGURED_ONCE} 并永久不再隐藏，
 * 重启也不回落；之后即使清空地址也不再隐藏。8 连击仅进程内临时展开，不写持久标记。</p>
 *
 * <p>旧 {@code HawkConfig.NEW_TVBOX_SETTINGS_UNLOCKED} 与 v3.1.46 的
 * {@link HawkConfig#CONFIG_MENU_RESTORED} 一律不再读写、不迁移。</p>
 *
 * <p>{@link #sUnlocked} = 8 连击进程内临时态；{@link #sRestored} = 持久已配置态缓存。
 * Hawk 读异常保守按未配置处理，写异常仅进程内生效。
 * 收藏 / 历史与直播入口属于用户数据 / 功能入口，不纳入本策略隐藏范围，锁定态常驻可见可点。</p>
 *
 * <p>v3.1.39：用户主动偏好 {@link HawkConfig#HOME_MODE}（自有片单 / 站源主页）持久化保存，
 * 与本类的解锁 / 持久态完全独立，互不读写。</p>
 */
public final class HiddenEntryPolicy {

    /**
     * 整行容器：锁定态 GONE，GONE 行由 FocusCoordinator.findFirstFocusable() 自动跳过。
     * D1：不含 rowApi——其子元素（llNewTvboxEntry / llApi / llApiRightGroup）由
     * SETTING_LEAVES 与 applyApiRowMode 精细管理，整行 GONE 会导致 8 连击入口不可见。
     * 不含 rowHistory——历史合并 / 历史记录属于用户数据入口，锁定态常驻可见。
     */
    private static final int[] SETTING_ROWS = {
            R.id.rowHomeMode, R.id.rowHomeApi, R.id.rowSourceManage, R.id.rowFilter,
            R.id.rowPlay, R.id.rowDanmu, R.id.rowRender,
            R.id.rowWallpaper, R.id.rowCacheLeft
    };

    /** 受控叶子入口：锁定态全部 GONE；可见态由 ModelSettingFragment.applyApiRowMode 等恢复。 */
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

    /** 8 连击进程内临时态，绝不读写持久化存储。 */
    public static boolean isUnlocked() {
        return sUnlocked;
    }

    /** 惰性读取持久已配置态；读异常保守返回 false，绝不让用户被意外永久展开。 */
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

    /** 统一的隐藏 / 展开判定：进程内 8 连击临时态或持久已配置态任一成立即展开。 */
    public static boolean isVisible() {
        return isUnlocked() || isRestored();
    }

    /**
     * 启动初始化（{@code App.onCreate()} 中 {@code Hawk.init().build()} 之后调用）：
     * 读持久标记；若为 false 但当前 API / 历史 / 线路列表任一非空，则补写标记并永久不再隐藏。
     */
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

    /** 已在配置页输入 / 选择过配置接口：写入持久标记，重启也不再隐藏。 */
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

    /** 8 连击达成：仅进程内临时展开，不写任何 Hawk 键，也不永久化。 */
    public static void unlock() {
        sUnlocked = true;
    }

    /** 仅清进程内临时展开态，不写 Hawk；已持久配置时 isVisible() 仍恒 true。 */
    public static void reset() {
        sUnlocked = false;
    }

    /** 首页隐藏态：锁定态标题承接 8 连击；可见态恢复正常标题与常规焦点。 */
    public static void applyHome(HomeActivity activity) {
        if (activity == null) return;
        activity.applyHiddenHomeState();
    }

    /** 设置页隐藏态隐藏 / 可见态恢复；保留关于（检查更新）与历史偏好项。 */
    public static void applySetting(ModelSettingFragment fragment) {
        if (fragment == null) return;
        boolean visible = isVisible();
        for (int id : SETTING_ROWS) {
            View v = fragment.findViewById(id);
            if (v != null) v.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        for (int id : SETTING_LEAVES) {
            View v = fragment.findViewById(id);
            if (v == null) continue;
            if (visible && isManaged(id)) continue;
            v.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private static boolean isManaged(int id) {
        for (int managed : SETTING_MANAGED) {
            if (managed == id) return true;
        }
        return false;
    }
}
