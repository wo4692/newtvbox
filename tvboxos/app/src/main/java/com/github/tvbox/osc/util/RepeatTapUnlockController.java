package com.github.tvbox.osc.util;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import com.github.tvbox.osc.util.focus.FocusCoordinator;

/**
 * 连续确认键/鼠标左键解锁控制器（纯 Android SDK，无业务依赖）。
 * <p>
 * 在目标 View 的 OnKeyListener / OnTouchListener 层拦截事件，先于 View.performClick()
 * 与 FastClickCheckUtil 的 500ms 防抖生效；固定时间窗口内达到指定次数后触发解锁。
 */
public final class RepeatTapUnlockController
        implements View.OnTouchListener, View.OnKeyListener {

    public interface Listener {
        void onStep(int count);

        void onUnlocked();

        boolean onBackPressed();
    }

    private static final long MIN_STEP_INTERVAL_MS = 60L;
    /** 混合输入（如 AirMouse 同时上报 touch 与 DPAD_CENTER）跨来源防双计数窗口 */
    private static final long CROSS_SOURCE_GUARD_MS = 120L;

    private final View target;
    private final int requiredCount;
    private final long windowMs;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeoutRunnable = new Runnable() {
        @Override
        public void run() {
            reset();
        }
    };

    private int count;
    private long windowStartMs;
    private long lastStepMs;
    private boolean backConsumed;
    private boolean touchDownAccepted;
    private int lastStepSource; // 1=Key, 2=Touch

    public RepeatTapUnlockController(View target, int requiredCount,
                                     long windowMs, Listener listener) {
        this.target = target;
        this.requiredCount = requiredCount;
        this.windowMs = windowMs;
        this.listener = listener;
        // v3.1.27：8 连击目标走自身 DOWN 计数，向全局两步确认闸门注册幂等豁免
        FocusCoordinator.registerExempt(target);
        target.setOnTouchListener(this);
        target.setOnKeyListener(this);
    }

    /** 清零计数并移除超时任务 */
    public void reset() {
        count = 0;
        windowStartMs = 0L;
        lastStepMs = 0L;
        backConsumed = false;
        touchDownAccepted = false;
        lastStepSource = 0;
        handler.removeCallbacks(timeoutRunnable);
    }

    /** 销毁控制器，解除目标 View 上的监听 */
    public void destroy() {
        reset();
        target.setOnTouchListener(null);
        target.setOnKeyListener(null);
        FocusCoordinator.unregisterExempt(target);
    }

    @Override
    public boolean onKey(View v, int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // 仅当信息面板由本控制器消费 BACK 时，才成对消费 DOWN/UP，避免吞掉正常的返回键
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                reset();
                backConsumed = listener != null && listener.onBackPressed();
                return backConsumed;
            }
            if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean consumed = backConsumed;
                backConsumed = false;
                return consumed;
            }
            return false;
        }
        boolean confirmKey = keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (!confirmKey) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) reset();
            return false;
        }
        // 遥控器 OK：DOWN 消费，UP 计时（与 GridFilterKVAdapter 项目惯例一致，避免 performClick 误触发）
        if (event.getAction() == KeyEvent.ACTION_DOWN) return true;
        if (event.getAction() == KeyEvent.ACTION_UP && event.getRepeatCount() == 0) onStep(1);
        return true;
    }

    @Override
    public boolean onTouch(View v, MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            int src = event.getSource(), buttons = event.getButtonState();
            // D7：纯触屏输入源同样计入，FocusCoordinator 已排除 touchscreen 的两步确认闸门
            boolean pointer = (src & (InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_TOUCHPAD
                    | InputDevice.SOURCE_TOUCHSCREEN)) != 0;
            boolean primaryOnly = (buttons & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY
                    | MotionEvent.BUTTON_BACK | MotionEvent.BUTTON_FORWARD)) == 0;
            touchDownAccepted = pointer && primaryOnly;
            if (!touchDownAccepted) return false;
            v.requestFocus();
            onStep(2);
        }
        return touchDownAccepted;
    }

    private void onStep(int source) {
        long now = SystemClock.uptimeMillis();
        if (now - lastStepMs < MIN_STEP_INTERVAL_MS) return;
        if (source != lastStepSource && now - lastStepMs < CROSS_SOURCE_GUARD_MS) return;
        if (count == 0 || now - windowStartMs > windowMs) {
            reset();
            windowStartMs = now;
            handler.postDelayed(timeoutRunnable, windowMs);
        }
        lastStepMs = now;
        count++;
        lastStepSource = source;
        if (listener != null) listener.onStep(count);
        if (count >= requiredCount) {
            reset();
            if (listener != null) listener.onUnlocked();
        }
    }
}
