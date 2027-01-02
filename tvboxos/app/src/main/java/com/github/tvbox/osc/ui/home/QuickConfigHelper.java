package com.github.tvbox.osc.ui.home;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;

import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.ui.activity.SettingActivity;
import com.github.tvbox.osc.ui.dialog.ApiDialog;
import com.github.tvbox.osc.ui.fragment.ModelSettingFragment;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.HistoryHelper;
import com.orhanobut.hawk.Hawk;

import org.greenrobot.eventbus.EventBus;

/**
 * 首页快捷行「配置」入口公共 helper：直接弹出 {@link ApiDialog}，复用设置页的
 * {@link ModelSettingFragment#applyConfigSilentlyThenReturn(Activity)} 静默生效流程。
 * 本类不内置任何片源接口、订阅或 URL。
 */
public final class QuickConfigHelper {

    private QuickConfigHelper() {
    }

    public static void showApiDialog(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        final ApiDialog dialog = new ApiDialog(activity);
        final boolean[] registered = new boolean[]{false};
        dialog.setOnListener(new ApiDialog.OnListener() {
            @Override
            public void onchange(String api) {
                // 空配置不写入 Hawk、不触发配置生效，保留既有 API_URL
                if (api == null || api.trim().isEmpty()) return;
                String newApi = api.trim();
                String oldApi = Hawk.get(HawkConfig.API_URL, "");
                Hawk.put(HawkConfig.API_URL, newApi);
                if (!HistoryHelper.isApiLineHistory(newApi)) {
                    HistoryHelper.clearApiLineList();
                }
                if (!oldApi.equals(newApi)) {
                    ModelSettingFragment.applyConfigSilentlyThenReturn(activity);
                }
            }

            @Override
            public void onLocalConfig(boolean live) {
                // 本地配置文件选择依赖文件选择器与 onActivityResult 承接，转由设置页「配置」行完成。
                dialog.dismiss();
                activity.startActivity(new Intent(activity, SettingActivity.class));
            }
        });
        // BaseDialog.show() 在 Activity finishing 时会直接 return；
        // 必须在真正 show 成功后才 register，否则 onDismiss 不触发导致 EventBus 永久泄漏。
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                if (!registered[0]) {
                    EventBus.getDefault().register(dialog);
                    registered[0] = true;
                }
            }
        });
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (registered[0]) {
                    if (EventBus.getDefault().isRegistered(dialog)) {
                        EventBus.getDefault().unregister(dialog);
                    }
                    registered[0] = false;
                }
                if (activity instanceof BaseActivity) {
                    ((BaseActivity) activity).hideSysBar();
                }
            }
        });
        dialog.show();
    }
}
