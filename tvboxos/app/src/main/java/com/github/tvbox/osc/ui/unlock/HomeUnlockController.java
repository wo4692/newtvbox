package com.github.tvbox.osc.ui.unlock;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import com.github.tvbox.osc.ui.activity.HomeActivity;
import com.github.tvbox.osc.ui.activity.SettingActivity;
import com.github.tvbox.osc.util.RepeatTapUnlockController;

/**
 * 首页「片单」标题 8 连击 / 2s 解锁完整设置页。
 *
 * <p>基于既有 {@link RepeatTapUnlockController} 在 OnKeyListener / OnTouchListener 层消费事件，
 * 不触发 {@code performClick} / {@code FastClickCheckUtil}；解锁态只写进程内
 * {@link HiddenEntryPolicy}，绝不写 Hawk。</p>
 */
public final class HomeUnlockController {

    public static final int TAPS = 8;
    public static final long WINDOW_MS = 2000L;

    private final RepeatTapUnlockController controller;

    public HomeUnlockController(HomeActivity activity, View titleView) {
        controller = new RepeatTapUnlockController(titleView, TAPS, WINDOW_MS,
                new RepeatTapUnlockController.Listener() {
                    @Override
                    public void onStep(int count) {
                        // 静默计数：不弹信息面板、不写持久化态
                    }

                    @Override
                    public void onUnlocked() {
                        HiddenEntryPolicy.unlock();
                        HiddenEntryPolicy.applyHome(activity);
                        if (activity != null && !activity.isFinishing()) {
                            Toast.makeText(activity, "已打开完整设置页", Toast.LENGTH_SHORT).show();
                            Bundle b = new Bundle();
                            b.putBoolean(SettingActivity.EXTRA_FROM_DETAIL, false);
                            activity.jumpActivity(SettingActivity.class, b);
                        }
                    }

                    @Override
                    public boolean onBackPressed() {
                        HiddenEntryPolicy.reset();
                        return false;
                    }
                });
    }

    public void reset() {
        if (controller != null) controller.reset();
    }

    public void destroy() {
        if (controller != null) controller.destroy();
    }
}
