package com.github.tvbox.osc.ui.unlock;

import android.view.View;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.ui.activity.HomeActivity;
import com.github.tvbox.osc.ui.fragment.ModelSettingFragment;

/**
 * 播放 / 配置相关入口隐藏策略（仅进程内态，永不写 Hawk）。
 *
 * <p>重启 APP 后自动恢复隐藏；旧 {@code HawkConfig.NEW_TVBOX_SETTINGS_UNLOCKED} 键值一律忽略。
 * 连续单击首页左上角「片单」标题 8 次解锁完整设置页；从首页进入的设置页 BACK / onDestroy、
 * 以及 HomeActivity.onResume 均复位到 LOCKED；从简介页进入的设置页返回时保留解锁态以便重试配置。</p>
 *
 * <p>v3.1.39：用户主动偏好 {@code HawkConfig.HOME_MODE}（自有片单 / 站源主页）持久化保存，
 * 与本类的进程内解锁态完全独立，互不读写。</p>
 */
public final class HiddenEntryPolicy {

    /**
     * 整行容器：锁定态 GONE，GONE 行由 FocusCoordinator.findFirstFocusable() 自动跳过。
     * D1：不含 rowApi——其子元素（llNewTvboxEntry / llApi / llApiRightGroup）由
     * SETTING_LEAVES 与 applyApiRowMode 精细管理，整行 GONE 会导致 8 连击入口不可见。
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

    private HiddenEntryPolicy() {
    }

    public static boolean isUnlocked() {
        return sUnlocked;
    }

    public static void unlock() {
        sUnlocked = true;
    }

    public static void reset() {
        sUnlocked = false;
    }

    /** 首页隐藏态：禁用配置地址入口与 MENU 切源，标题获得焦点以承接 8 连击。 */
    public static void applyHome(HomeActivity activity) {
        if (activity == null) return;
        activity.applyHiddenHomeState();
    }

    /** 设置页隐藏态隐藏 / 解锁态恢复；保留关于（检查更新）与历史记录项。 */
    public static void applySetting(ModelSettingFragment fragment) {
        if (fragment == null) return;
        boolean unlocked = sUnlocked;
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
