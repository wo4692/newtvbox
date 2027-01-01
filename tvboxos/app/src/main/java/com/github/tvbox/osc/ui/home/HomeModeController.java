package com.github.tvbox.osc.ui.home;

import android.text.TextUtils;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

/**
 * v3.1.39 主页模式状态机（纯逻辑，不持有任何 View 引用）。
 *
 * <p>三层状态严格分离：
 * <ul>
 *   <li>偏好层：{@link HawkConfig#HOME_MODE} 持久化 1=站源主页（默认）/ 0=自有片单，
 *       与隐藏入口策略 {@code HiddenEntryPolicy} 完全独立，绝不读写旧 {@code NEW_TVBOX_SETTINGS_UNLOCKED}；</li>
 *   <li>安全门层：{@code HiddenEntryPolicy.isVisible()} 仅控制设置页前几行播放相关选项可见性；</li>
 *   <li>运行态层：{@link #effectiveMode} + {@code ownHomeFallback} + {@link #sourceHomePending}。</li>
 * </ul>
 * 优先级铁律：手动 SOURCE > 自动降级备胎 ownHomeFallback > 默认 SOURCE（前置未就绪时视觉回落 OWN pending）。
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
    private int effectiveMode = HawkConfig.HOME_MODE_SOURCE;
    private boolean sourceHomePending;
    /** 防重复 Toast：同一轮未就绪引导只提示一次，成功进入站源或手动切回自有片单后复位。 */
    private boolean tipShown;
    /** P1：当前站源主页分类所对应的配置地址；用于识别配置变更后自动重拉分类。 */
    private String lastAppliedApiUrl = "";

    public HomeModeController(Host host) {
        this.host = host;
    }

    /** 读取用户主动偏好；Hawk 异常一律回落 1（默认站源主页），已持久化偏好不迁移、不覆写。 */
    public static int readSavedMode() {
        try {
            return Hawk.get(HawkConfig.HOME_MODE, HawkConfig.HOME_MODE_SOURCE);
        } catch (Throwable ignored) {
            return HawkConfig.HOME_MODE_SOURCE;
        }
    }

    /** 写入用户主动偏好；Hawk 异常静默忽略，绝不崩溃。 */
    public static void writeSavedMode(int mode) {
        try {
            Hawk.put(HawkConfig.HOME_MODE, mode == HawkConfig.HOME_MODE_SOURCE
                    ? HawkConfig.HOME_MODE_SOURCE : HawkConfig.HOME_MODE_OWN);
        } catch (Throwable ignored) {
        }
    }

    /** 读取当前用户配置地址（Hawk 异常回落空串）。 */
    public static String currentApiUrl() {
        try {
            String api = Hawk.get(HawkConfig.API_URL, "");
            return api == null ? "" : api;
        } catch (Throwable ignored) {
            return "";
        }
    }

    public int getSavedMode() {
        return readSavedMode();
    }

    public void saveMode(int mode) {
        writeSavedMode(mode);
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
            if (currentApiUrl().isEmpty()) return false;
            return ApiConfig.get().getSourceBeanList() != null
                    && !ApiConfig.get().getSourceBeanList().isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void onInit() {
        effectiveMode = getSavedMode();
        sourceHomePending = false;
        // 冷启动时以当前生效配置地址作为基线，避免静默 loadConfig 成功后重复重拉分类
        lastAppliedApiUrl = currentApiUrl();
        if (effectiveMode == HawkConfig.HOME_MODE_SOURCE && !isPrerequisiteReady()) {
            // Q2：保留偏好=1 + pending，视觉回落自有片单并 Toast 引导
            sourceHomePending = true;
            effectiveMode = HawkConfig.HOME_MODE_OWN;
            host.showSuccess();
            host.resetHomeFocus();
            host.buildOwnHome();
            if (!tipShown) {
                host.toast(R.string.home_source_needed_tip);
                tipShown = true;
            }
            return;
        }
        applyMode(effectiveMode);
    }

    /** 用户切换主页模式（偏好持久化；锁定态设置页不可触达本行）。 */
    public void applyMode(int mode) {
        if (host.isActivityUnavailable()) return;
        tipShown = false;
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
            if (!tipShown) {
                host.toast(R.string.home_source_needed_tip);
                tipShown = true;
            }
            return;
        }
        sourceHomePending = false;
        effectiveMode = HawkConfig.HOME_MODE_SOURCE;
        lastAppliedApiUrl = currentApiUrl();
        host.showLoading();
        host.loadConfigThenRequestSourceSort();
    }

    /**
     * 播放配置与 jar 就绪后：
     * <ul>
     *   <li>尚未进入 SOURCE（pending）→ 自动续接站源主页；</li>
     *   <li>P1：已在 SOURCE 但生效 API_URL 变化 → 取消旧请求并按新配置重拉分类；</li>
     *   <li>已在 SOURCE 且 API_URL 未变 → 早退，避免冷启动静默加载重复请求。</li>
     * </ul>
     */
    public void onConfigApplied() {
        if (host.isActivityUnavailable()) return;
        if (getSavedMode() != HawkConfig.HOME_MODE_SOURCE) return;
        String apiUrl = currentApiUrl();
        if (effectiveMode == HawkConfig.HOME_MODE_SOURCE) {
            if (TextUtils.equals(lastAppliedApiUrl, apiUrl)) return;
            lastAppliedApiUrl = apiUrl;
            if (!isPrerequisiteReady()) {
                onUnavailable();
                return;
            }
            host.cancelPendingSort();
            tipShown = false;
            host.showLoading();
            host.loadConfigThenRequestSourceSort();
            return;
        }
        if (!isPrerequisiteReady()) return;
        sourceHomePending = false;
        effectiveMode = HawkConfig.HOME_MODE_SOURCE;
        tipShown = false;
        lastAppliedApiUrl = apiUrl;
        host.showLoading();
        host.loadConfigThenRequestSourceSort();
    }

    /** 站源分类已成功渲染。 */
    public void onSourceModeEnter() {
        sourceHomePending = false;
        effectiveMode = HawkConfig.HOME_MODE_SOURCE;
        lastAppliedApiUrl = currentApiUrl();
        tipShown = false;
    }

    /**
     * P2/P8：配置拉取失败或空 API / 空 home key → 保留偏好=1 + pending，视觉回落自有片单并
     * 补轻量引导 Toast，等 TYPE_CONFIG_APPLIED 续接；绝不弹配置错误框。
     */
    public void onUnavailable() {
        if (host.isActivityUnavailable()) return;
        if (getSavedMode() != HawkConfig.HOME_MODE_SOURCE) return;
        sourceHomePending = true;
        effectiveMode = HawkConfig.HOME_MODE_OWN;
        host.cancelPendingSort();
        host.setSkipNextUpdate();
        host.resetHomeFocus();
        host.buildOwnHome();
        host.showSuccess();
        if (!tipShown) {
            host.toast(R.string.home_source_needed_tip);
            tipShown = true;
        }
    }

    /** P2：站源返回空分类 → Toast 说明并视觉回落自有片单，但保留偏好=1 + pending，绝不静默清掉用户偏好。 */
    public void onSortEmpty() {
        if (host.isActivityUnavailable()) return;
        host.toast(R.string.home_mode_source_empty_tip);
        sourceHomePending = true;
        effectiveMode = HawkConfig.HOME_MODE_OWN;
        host.cancelPendingSort();
        host.setSkipNextUpdate();
        host.resetHomeFocus();
        host.buildOwnHome();
        host.showSuccess();
    }

    /** 退出手动 SOURCE：取消在途请求、防在途 sortResult 回灌、恢复自有片单与焦点链。 */
    public void onManualSourceExited() {
        host.cancelPendingSort();
        host.setSkipNextUpdate();
        effectiveMode = HawkConfig.HOME_MODE_OWN;
        sourceHomePending = false;
        tipShown = false;
        lastAppliedApiUrl = "";
        host.resetHomeFocus();
        host.buildOwnHome();
        host.showSuccess();
        host.checkContentLibraryFallback();
    }
}
