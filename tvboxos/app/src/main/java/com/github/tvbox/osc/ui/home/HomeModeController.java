package com.github.tvbox.osc.ui.home;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

/**
 * v3.1.39 主页模式状态机（纯逻辑，不持有任何 View 引用）。
 *
 * <p>三层状态严格分离：
 * <ul>
 *   <li>偏好层：{@link HawkConfig#HOME_MODE} 持久化 0=自有片单（默认）/ 1=站源主页，
 *       与进程内解锁态 {@code HiddenEntryPolicy} 完全独立，绝不写 {@code NEW_TVBOX_SETTINGS_UNLOCKED}；</li>
 *   <li>安全门层：{@code HiddenEntryPolicy.sUnlocked} 仅控制设置入口可见性；</li>
 *   <li>运行态层：{@link #effectiveMode} + {@code ownHomeFallback} + {@link #sourceHomePending}。</li>
 * </ul>
 * 优先级铁律：手动 SOURCE > 自动降级备胎 ownHomeFallback > 默认 OWN。
 * 手动 SOURCE 时禁用内容库连续失败降级检查。</p>
 */
public final class HomeModeController {

    public interface Host {
        void showSuccess();

        void showLoading();

        /** 顺序：clearHomePages → 必要时 changeTop(false) → HiddenEntryPolicy.applyHome。 */
        void resetHomeFocus();

        void buildOwnHome();

        void loadConfigThenRequestSourceSort();

        void cancelPendingSort();

        void checkContentLibraryFallback();

        void setSkipNextUpdate();

        void toast(int resId);

        boolean isActivityUnavailable();
    }

    private final Host host;
    private int effectiveMode = HawkConfig.HOME_MODE_OWN;
    private boolean sourceHomePending;

    public HomeModeController(Host host) {
        this.host = host;
    }

    /** 读取用户主动偏好；Hawk 异常一律回落 0（默认自有片单）。 */
    public int getSavedMode() {
        try {
            return Hawk.get(HawkConfig.HOME_MODE, HawkConfig.HOME_MODE_OWN);
        } catch (Throwable ignored) {
            return HawkConfig.HOME_MODE_OWN;
        }
    }

    public void saveMode(int mode) {
        try {
            Hawk.put(HawkConfig.HOME_MODE, mode == HawkConfig.HOME_MODE_SOURCE
                    ? HawkConfig.HOME_MODE_SOURCE : HawkConfig.HOME_MODE_OWN);
        } catch (Throwable ignored) {
        }
    }

    public boolean isManualSourceMode() {
        return effectiveMode == HawkConfig.HOME_MODE_SOURCE;
    }

    public boolean isSourceHomePending() {
        return sourceHomePending;
    }

    /** 前置就绪：API_URL 非空且 ApiConfig 已解析出至少一个站点源。 */
    public static boolean isPrerequisiteReady() {
        try {
            String api = Hawk.get(HawkConfig.API_URL, "");
            if (api == null || api.isEmpty()) return false;
            return ApiConfig.get().getSourceBeanList() != null
                    && !ApiConfig.get().getSourceBeanList().isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void onInit() {
        effectiveMode = getSavedMode();
        sourceHomePending = false;
        if (effectiveMode == HawkConfig.HOME_MODE_SOURCE && !isPrerequisiteReady()) {
            // Q2：保留偏好=1 + pending，视觉回落自有片单并 Toast 引导
            sourceHomePending = true;
            effectiveMode = HawkConfig.HOME_MODE_OWN;
            host.showSuccess();
            host.resetHomeFocus();
            host.buildOwnHome();
            host.toast(R.string.home_source_needed_tip);
            return;
        }
        applyMode(effectiveMode);
    }

    /** 用户切换主页模式（偏好持久化；锁定态设置页不可触达本行）。 */
    public void applyMode(int mode) {
        if (host.isActivityUnavailable()) return;
        int target = mode == HawkConfig.HOME_MODE_SOURCE
                ? HawkConfig.HOME_MODE_SOURCE : HawkConfig.HOME_MODE_OWN;
        saveMode(target);
        if (target == HawkConfig.HOME_MODE_OWN) {
            onManualSourceExited();
            return;
        }
        if (!isPrerequisiteReady()) {
            sourceHomePending = true;
            effectiveMode = HawkConfig.HOME_MODE_OWN;
            host.showSuccess();
            host.resetHomeFocus();
            host.buildOwnHome();
            host.toast(R.string.home_source_needed_tip);
            return;
        }
        sourceHomePending = false;
        effectiveMode = HawkConfig.HOME_MODE_SOURCE;
        host.showLoading();
        host.loadConfigThenRequestSourceSort();
    }

    /** 播放配置与 jar 就绪后自动续接尚未进入的站源主页。 */
    public void onConfigApplied() {
        if (host.isActivityUnavailable()) return;
        if (getSavedMode() != HawkConfig.HOME_MODE_SOURCE) return;
        if (effectiveMode == HawkConfig.HOME_MODE_SOURCE) return;
        if (!isPrerequisiteReady()) return;
        sourceHomePending = false;
        effectiveMode = HawkConfig.HOME_MODE_SOURCE;
        host.showLoading();
        host.loadConfigThenRequestSourceSort();
    }

    /** 站源分类已成功渲染。 */
    public void onSourceModeEnter() {
        sourceHomePending = false;
        effectiveMode = HawkConfig.HOME_MODE_SOURCE;
    }

    /** 配置拉取失败：保留偏好与 pending，视觉回落自有片单，等 TYPE_CONFIG_APPLIED 续接；仅 LOG.i 不弹配置错误框。 */
    public void onUnavailable() {
        if (host.isActivityUnavailable()) return;
        if (getSavedMode() != HawkConfig.HOME_MODE_SOURCE) return;
        sourceHomePending = true;
        effectiveMode = HawkConfig.HOME_MODE_OWN;
        host.resetHomeFocus();
        host.buildOwnHome();
        host.showSuccess();
    }

    /** 站源无分类：Toast 说明并写回偏好 0，回到自有片单。 */
    public void onSortEmpty() {
        if (host.isActivityUnavailable()) return;
        host.toast(R.string.home_mode_source_empty_tip);
        saveMode(HawkConfig.HOME_MODE_OWN);
        onManualSourceExited();
    }

    /** 退出手动 SOURCE：取消在途请求、防在途 sortResult 回灌、恢复自有片单与焦点链。 */
    public void onManualSourceExited() {
        host.cancelPendingSort();
        host.setSkipNextUpdate();
        effectiveMode = HawkConfig.HOME_MODE_OWN;
        sourceHomePending = false;
        host.resetHomeFocus();
        host.buildOwnHome();
        host.showSuccess();
        host.checkContentLibraryFallback();
    }
}
