package com.github.tvbox.osc.ui.unlock;

import android.view.View;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.ui.activity.HomeActivity;
import com.github.tvbox.osc.ui.fragment.ModelSettingFragment;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

/**
 * 播放 / 配置相关入口隐藏策略（8 连击解锁一次后永久恢复）。
 *
 * <p>全新安装默认隐藏配置菜单；连续单击首页左上角「片单」标题 8 次、设置页「NEW TVBOX」入口 8 次，
 * 或简介页无源空态提示 8 次后，写入 {@link HawkConfig#CONFIG_MENU_RESTORED} 并永久恢复配置菜单，
 * 重启 APP 不再隐藏。旧 {@code HawkConfig.NEW_TVBOX_SETTINGS_UNLOCKED} 键一律忽略，不做迁移，
 * 避免老用户被误永久解锁。</p>
 *
 * <p>{@link #sRestored} 惰性缓存持久态；Hawk 读异常保守按未恢复处理，写异常仅进程内生效。
 * 收藏 / 历史这类用户数据入口不纳入本策略隐藏范围，锁定态也常驻可见可点。</p>
 *
 * <p>v3.1.39：用户主动偏好 {@link HawkConfig#HOME_MODE}（自有片单 / 站源主页）持久化保存，
 * 与本类的解锁 / 恢复态完全独立，互不读写。</p>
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

    /** 受控叶子入口：锁定态全部 GONE；解锁态由 ModelSettingFragment.applyApiRowMode 等恢复。 */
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

    /** 解锁后由 ModelSettingFragment 独立管理的行，applySetting 不直接改其可见性。 */
    private static final int[] SETTING_MANAGED = {
            R.id.llApi, R.id.llApiRightGroup, R.id.llNewTvboxEntry, R.id.llDebug
    };

    private static volatile boolean sUnlocked = false;
    private static volatile boolean sRestored = false;
    private static volatile boolean sRestoredLoaded = false;

    private HiddenEntryPolicy() {
    }

    /** 惰性读取持久恢复态；读异常保守返回未恢复，绝不让用户被意外解锁。 */
    private static void ensureRestoredLoaded() {
        if (sRestored || sRestoredLoaded) return;
        synchronized (HiddenEntryPolicy.class) {
            if (sRestored || sRestoredLoaded) return;
            try {
                sRestored = Hawk.get(HawkConfig.CONFIG_MENU_RESTORED, false);
            } catch (Throwable ignored) {
                sRestored = false;
            }
            sRestoredLoaded = true;
        }
    }

    public static boolean isUnlocked() {
        ensureRestoredLoaded();
        return sUnlocked || sRestored;
    }

    /** 8 连击达成：进程内立即解锁，并尽力持久恢复；写异常仅进程内生效。 */
    public static void unlock() {
        sUnlocked = true;
        try {
            if (Hawk.put(HawkConfig.CONFIG_MENU_RESTORED, true)) {
                sRestored = true;
                sRestoredLoaded = true;
            }
        } catch (Throwable ignored) {
        }
    }

    /** 仅清进程内临时解锁态，不写 Hawk；已 sRestored 时 isUnlocked() 恒 true。 */
    public static void reset() {
        sUnlocked = false;
    }

    /** 首页隐藏态：锁定态标题承接 8 连击；已恢复态恢复正常标题与常规焦点。 */
    public static void applyHome(HomeActivity activity) {
        if (activity == null) return;
        activity.applyHiddenHomeState();
    }

    /** 设置页隐藏态隐藏 / 解锁态恢复；保留关于（检查更新）与历史偏好项。 */
    public static void applySetting(ModelSettingFragment fragment) {
        if (fragment == null) return;
        boolean unlocked = isUnlocked();
        for (int id : SETTING_ROWS) {
            View v = fragment.findViewById(id);
            if (v != null) v.setVisibility(unlocked ? View.VISIBLE : View.GONE);
        }
        for (int id : SETTING_LEAVES) {
            View v = fragment.findViewById(id);
            if (v == null) continue;
            if (unlocked && isManaged(id)) continue;
            v.setVisibility(unlocked ? View.VISIBLE : View.GONE);
        }
    }

    private static boolean isManaged(int id) {
        for (int managed : SETTING_MANAGED) {
            if (managed == id) return true;
        }
        return false;
    }
}
