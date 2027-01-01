package com.github.tvbox.osc.util.focus;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.EditText;

import androidx.recyclerview.widget.RecyclerView;

import com.github.tvbox.osc.R;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * v3.1.27 全局「鼠标与 D-Pad 焦点防冲突」协调器（单例，无第三方依赖）。
 *
 * <p>唯一焦点真值 = {@code Window.getDecorView().findFocus()}；所有列表选中态 / 适配器 focusPos
 * 仅作为派生视觉态由 {@code OnFocusChangeListener} 同步。</p>
 *
 * <ul>
 *   <li>{@link InputMode}：DPAD_MODE ⇄ MOUSE_MODE 互斥；切模式绝不清除真实焦点；</li>
 *   <li>HoverGate：DecorView 上吞掉 DPAD_MODE 与飞鼠抖动区间的 {@code ACTION_HOVER_*}，
 *       仅视觉门控，永不 requestFocus；播放器控制区 Hover 放行；</li>
 *   <li>TwoStepGate：DOWN 快照按下前焦点与命中目标，UP 按「拖拽 / 首击移焦并消费 /
 *       再击执行业务」分流，仅对 {@code SOURCE_MOUSE | SOURCE_TOUCHPAD} 左键生效；</li>
 *   <li>FocusStack：弹窗 show 前快照 trigger、show 后按需补默认焦点、dismiss 后链式恢复；</li>
 *   <li>FocusAnchor：异步刷新后按稳定 key 回焦。</li>
 * </ul>
 */
public final class FocusCoordinator {

    /** 豁免标记 key（{@code R.id.focus_coordinator_exempt}），幂等，不覆盖业务 tag。 */
    private static final int EXEMPT_TAG_KEY = R.id.focus_coordinator_exempt;
    /** 飞鼠有效位移阈值（px）。 */
    private static final float MOVE_THRESHOLD_PX = 8f;
    /** 飞鼠抖动时间窗（ms）。 */
    private static final long JITTER_WINDOW_MS = 100L;

    private static InputMode sMode = InputMode.DPAD_MODE;
    private static WeakReference<Activity> sActivityRef = new WeakReference<Activity>(null);
    private static WeakReference<View> sDecorRef = new WeakReference<View>(null);
    /** S3：弹窗与 Activity 均弱引用，trigger 强引用（生命周期短于弹窗栈）。 */
    private static final List<ModalEntry> sModals = new ArrayList<ModalEntry>();

    // Hover 防抖状态
    private static float sHoverX = Float.NaN;
    private static float sHoverY = Float.NaN;
    private static long sHoverTime = 0L;

    // TwoStepGate 快照
    private static boolean sGateActive = false;
    private static boolean sPointerDown = false;
    /** DOWN 所属窗口 DecorView，用于 UP/CANCEL 跨窗口快照归属校验，避免 Activity/Dialog 事件串扰。 */
    private static View sDownDecor = null;
    private static View sDownTarget = null;
    private static View sFocusBeforeDown = null;
    private static float sDownX = 0f;
    private static float sDownY = 0f;
    private static boolean sDrag = false;
    /** S1：系统 touchSlop，超过该阈值才判为拖拽并放行 UP 交还 RecyclerView fling。 */
    private static float sTouchSlopPx = MOVE_THRESHOLD_PX;

    private static final Rect sTempRect = new Rect();

    private FocusCoordinator() {
    }

    private static final class ModalEntry {
        final WeakReference<Dialog> dialogRef;
        final WeakReference<Activity> activityRef;
        final View trigger;

        ModalEntry(Dialog dialog, View trigger, Activity activity) {
            this.dialogRef = new WeakReference<Dialog>(dialog);
            this.activityRef = new WeakReference<Activity>(activity);
            this.trigger = trigger;
        }
    }

    // ---------------- 生命周期绑定 ----------------

    /** {@code BaseActivity.onCreate} 调用：安装 DecorView HoverGate 与全局焦点派生监听。 */
    public static void bind(Activity activity) {
        if (activity == null || activity.getWindow() == null) return;
        final View decor = activity.getWindow().getDecorView();
        sActivityRef = new WeakReference<Activity>(activity);
        sDecorRef = new WeakReference<View>(decor);
        decor.setOnHoverListener(new HoverGate(decor));
        applyModeVisuals();
        try {
            decor.getViewTreeObserver().addOnGlobalFocusChangeListener(
                    new ViewTreeObserver.OnGlobalFocusChangeListener() {
                        @Override
                        public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                            if (newFocus == null || !newFocus.isAttachedToWindow()) return;
                            RecyclerView rv = FocusAnchor.findRecyclerViewAncestor(newFocus);
                            if (rv == null) return;
                            int pos = FocusAnchor.positionOf(rv, newFocus);
                            if (pos >= 0) FocusAnchor.rememberFromFocus(rv, pos, newFocus);
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    public static View currentFocus(Activity activity) {
        if (activity == null || activity.getWindow() == null) return null;
        View decor = activity.getWindow().getDecorView();
        return decor == null ? null : decor.findFocus();
    }

    public static InputMode currentMode() {
        return sMode;
    }

    // ---------------- 输入模式切换 ----------------

    /** BaseActivity.dispatchKeyEvent 调用：只切模式，返回 false 表示绝不消费按键。 */
    public static boolean onKey(Activity activity, KeyEvent event) {
        return onKey(activity == null ? null : activity.getWindow(), event);
    }

    /** BaseDialog.dispatchKeyEvent 调用：弹窗内按键同样维护全局输入模式。 */
    public static boolean onKey(Window window, KeyEvent event) {
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) return false;
        int keyCode = event.getKeyCode();
        boolean fromDpad = keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                || keyCode == KeyEvent.KEYCODE_BACK
                || keyCode == KeyEvent.KEYCODE_MENU
                || (event.getSource() & InputDevice.SOURCE_KEYBOARD) != 0;
        if (fromDpad) {
            sHoverX = Float.NaN;
            sHoverY = Float.NaN;
            sHoverTime = 0L;
            // 鼠标 DOWN 后插入 DPAD 键时立即丢弃陈旧快照，避免后续 UP 误按 sFocusBeforeDown 判定
            if (sGateActive) resetTouchState();
            setMode(InputMode.DPAD_MODE);
        }
        return false;
    }

    private static void setMode(InputMode mode) {
        boolean changed = sMode != mode;
        sMode = mode;
        if (changed) {
            applyModeVisuals();
        } else if (mode == InputMode.DPAD_MODE) {
            clearHoverState(sDecorRef.get());
        }
    }

    private static void applyModeVisuals() {
        View decor = sDecorRef.get();
        applyPointerIcon(decor);
        for (int i = 0; i < sModals.size(); i++) {
            Dialog dialog = sModals.get(i).dialogRef.get();
            if (dialog != null && dialog.isShowing() && dialog.getWindow() != null) {
                applyPointerIcon(dialog.getWindow().getDecorView());
            }
        }
        if (sMode == InputMode.DPAD_MODE) {
            clearHoverState(decor);
        }
    }

    /** API≥24 通过 DecorView.setPointerIcon 显隐系统光标；API<24 降级为 Hover 视觉门控。 */
    private static void applyPointerIcon(View decor) {
        if (decor == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        try {
            int type = sMode == InputMode.DPAD_MODE
                    ? PointerIcon.TYPE_NULL : PointerIcon.TYPE_ARROW;
            decor.setPointerIcon(PointerIcon.getSystemIcon(decor.getContext(), type));
        } catch (Throwable ignored) {
        }
    }

    /** M3：豁免子树（如播放器控制区）不清 hovered，避免影响其自有 Hover 视觉态。 */
    private static void clearHoverState(View view) {
        if (view == null || view.getTag(EXEMPT_TAG_KEY) == Boolean.TRUE) return;
        if (view.isHovered()) {
            try {
                view.setHovered(false);
            } catch (Throwable ignored) {
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                clearHoverState(group.getChildAt(i));
            }
        }
    }

    // ---------------- 鼠标两步确认闸门 ----------------

    /** BaseActivity.dispatchTouchEvent 调用：true = 全局消费，false = 交还框架分发。 */
    public static boolean onTouch(Activity activity, MotionEvent event) {
        return onTouch(activity == null ? null : activity.getWindow(), event);
    }

    /** BaseDialog.dispatchTouchEvent 调用。 */
    public static boolean onTouch(Window window, MotionEvent event) {
        if (window == null || event == null) return false;
        View decor = window.getDecorView();
        if (decor == null) return false;

        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_HOVER_MOVE
                || action == MotionEvent.ACTION_HOVER_ENTER
                || action == MotionEvent.ACTION_HOVER_EXIT) {
            return false; // Hover 由 HoverGate 处理
        }

        int src = event.getSource();
        // 飞鼠 / 触控鼠标常上报 MOUSE|TOUCHSCREEN 组合源，只要含 MOUSE/TOUCHPAD 位即进两步确认；
        // 纯 TOUCHSCREEN 不含这两位，仍维持原生单击
        boolean pointer = (src & (InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_TOUCHPAD)) != 0;

        if (action == MotionEvent.ACTION_DOWN) {
            sDownDecor = decor;
            sFocusBeforeDown = decor.findFocus();
            sDownX = event.getRawX();
            sDownY = event.getRawY();
            sDrag = false;
            sTouchSlopPx = ViewConfiguration.get(decor.getContext()).getScaledTouchSlop();
            sDownTarget = null;
            sGateActive = false;
            sPointerDown = pointer && isPrimaryButton(event);
            if (pointer) {
                // 有效鼠标按下 → MOUSE_MODE；真实焦点保持不动，直到左键点击迁移
                setMode(InputMode.MOUSE_MODE);
                if (sPointerDown) {
                    View hit = hitTest(decor, sDownX, sDownY);
                    if (hit != null && !isExempt(hit)) {
                        sDownTarget = findFocusableAncestor(hit, decor);
                        sGateActive = sDownTarget != null;
                    }
                }
            }
            return false;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            // S1：超过系统 touchSlop 才判拖拽，使 RecyclerView 能正常进入/完成 fling
            if (sGateActive && sPointerDown && distance(event) > sTouchSlopPx) {
                sDrag = true;
            }
            return false; // MOVE 不拦，保证列表滑动 / 下拉刷新正常工作
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            // 跨窗口快照归属校验：DOWN 与 UP/CANCEL 不在同一 DecorView 时直接丢弃，绝不复用陈旧快照
            if (sDownDecor != decor) {
                resetTouchState();
                return false;
            }
            if (!sGateActive) {
                resetTouchState();
                return false;
            }
            boolean consume;
            if (action == MotionEvent.ACTION_CANCEL) {
                consume = false;
            } else if (sDrag || isPullRefreshGesture(sDownTarget, event)) {
                // S1：真实拖拽或下拉刷新 → 放行 UP，交还 RecyclerView 完成 fling；
                // 超 touchSlop 后框架不会合成 click
                consume = false;
            } else if (distance(event) > MOVE_THRESHOLD_PX) {
                // 8px ~ touchSlop 的微小位移：消费 UP 取消 click，避免误触
                consume = true;
            } else if (sFocusBeforeDown != sDownTarget) {
                // 首击未聚焦卡片：迁移真实焦点并消费 UP，三层 click 监听全部静默，
                // 且不触发 FastClickCheckUtil.check(view) 的 500ms 冷却
                View target = sDownTarget;
                consume = requestRealFocus(target);
                if (consume) syncDerivedVisual(target);
            } else {
                // 再击同一已聚焦卡片：放行 UP 执行业务
                consume = false;
            }
            resetTouchState();
            return consume;
        }

        return false;
    }

    private static void resetTouchState() {
        sGateActive = false;
        sPointerDown = false;
        sDownDecor = null;
        sDownTarget = null;
        sFocusBeforeDown = null;
        sDrag = false;
    }

    private static boolean isPrimaryButton(MotionEvent event) {
        int buttons = event.getButtonState();
        if ((buttons & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY
                | MotionEvent.BUTTON_BACK | MotionEvent.BUTTON_FORWARD)) != 0) {
            return false;
        }
        return buttons == 0 || (buttons & MotionEvent.BUTTON_PRIMARY) != 0;
    }

    private static float distance(MotionEvent event) {
        return (float) Math.hypot(event.getRawX() - sDownX, event.getRawY() - sDownY);
    }

    /** GridFragment 下拉刷新手势：顶部不可上滚 + 纵向位移超过 6×touchSlop 且大于横向位移。 */
    private static boolean isPullRefreshGesture(View downTarget, MotionEvent event) {
        RecyclerView rv = FocusAnchor.findRecyclerViewAncestor(downTarget);
        if (rv == null || rv.canScrollVertically(-1)) return false;
        float dy = event.getRawY() - sDownY;
        float dx = event.getRawX() - sDownX;
        float threshold = ViewConfiguration.get(rv.getContext()).getScaledTouchSlop() * 6f;
        return dy > threshold && dy > Math.abs(dx);
    }

    /** 自顶向下命中测试：逆序遍历 ViewGroup 子项，取最上层包含坐标的 View。 */
    private static View hitTest(View root, float rawX, float rawY) {
        if (root == null || root.getVisibility() != View.VISIBLE) return null;
        if (!isPointInView(root, rawX, rawY)) return null;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View hit = hitTest(group.getChildAt(i), rawX, rawY);
                if (hit != null) return hit;
            }
        }
        return root;
    }

    /** M2：用 getGlobalVisibleRect 做可见祖先裁剪校验，避免命中被遮挡/不可见区域。 */
    private static boolean isPointInView(View view, float rawX, float rawY) {
        if (view == null || view.getVisibility() != View.VISIBLE
                || view.getWidth() <= 0 || view.getHeight() <= 0) return false;
        if (!view.getGlobalVisibleRect(sTempRect)) return false;
        return rawX >= sTempRect.left && rawX < sTempRect.right
                && rawY >= sTempRect.top && rawY < sTempRect.bottom;
    }

    /** M2：向上查找时排除 DecorView 自身，避免点击空区误吞 UP。 */
    private static View findFocusableAncestor(View view, View decor) {
        View cur = view;
        while (cur != null && cur != decor) {
            if (cur.isFocusable() && cur.getVisibility() == View.VISIBLE) return cur;
            ViewParent parent = cur.getParent();
            cur = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /** S5：先判 touch mode，再选焦点迁移方式，保证各种输入状态下都能真正聚焦。 */
    static boolean requestRealFocus(View view) {
        if (view == null || !view.isFocusable()) return false;
        if (view.isInTouchMode() || view.isFocusableInTouchMode()) {
            return view.requestFocusFromTouch() || view.requestFocus();
        }
        return view.requestFocus() || view.requestFocusFromTouch();
    }

    /** 将派生视觉态（TvRecyclerView.selectedPosition / activated）同步到真实焦点。 */
    static void syncDerivedVisual(View focused) {
        RecyclerView rv = FocusAnchor.findRecyclerViewAncestor(focused);
        if (rv == null) return;
        int pos = FocusAnchor.positionOf(rv, focused);
        FocusAnchor.syncSelectedPosition(rv, pos);
    }

    // ---------------- 豁免注册 ----------------

    /** 幂等标记两步确认豁免（向上查祖先时识别）；不覆盖业务 View 的普通 tag。 */
    public static void registerExempt(View view) {
        if (view != null) {
            view.setTag(EXEMPT_TAG_KEY, Boolean.TRUE);
        }
    }

    /** 解除豁免标记（如临时连击控制器 destroy 时），恢复目标 View 的常规两步确认闸门。 */
    public static void unregisterExempt(View view) {
        if (view != null && view.getTag(EXEMPT_TAG_KEY) == Boolean.TRUE) {
            view.setTag(EXEMPT_TAG_KEY, null);
        }
    }

    private static boolean isExempt(View view) {
        View cur = view;
        while (cur != null) {
            Object tag = cur.getTag(EXEMPT_TAG_KEY);
            if (tag == Boolean.TRUE) return true;
            if (cur instanceof EditText) return true;
            ViewParent parent = cur.getParent();
            cur = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    // ---------------- 弹窗焦点闭环 ----------------

    /** BaseDialog.show 前调用：快照 trigger 并入栈；非模态说明面板不得调用本方法。 */
    public static void pushModal(View trigger, Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        if (trigger == null) {
            Activity activity = sActivityRef.get();
            trigger = currentFocus(activity);
        }
        // 同 dialog 重复 show 时先清理旧条目，避免栈重复
        for (int i = sModals.size() - 1; i >= 0; i--) {
            if (sModals.get(i).dialogRef.get() == dialog) sModals.remove(i);
        }
        Activity activity = sActivityRef.get();
        sModals.add(new ModalEntry(dialog, trigger, activity));
    }

    /** S3：Activity.onDestroy 调用，清理本 Activity 及已回收的弹窗栈项并释放静态引用。 */
    public static void unbind(Activity activity) {
        for (int i = sModals.size() - 1; i >= 0; i--) {
            ModalEntry entry = sModals.get(i);
            Activity owner = entry.activityRef.get();
            Dialog dialog = entry.dialogRef.get();
            if (owner == null || dialog == null || owner == activity) {
                sModals.remove(i);
            }
        }
        if (activity != null && sActivityRef.get() == activity) {
            sActivityRef.clear();
            sDecorRef.clear();
        }
    }

    /** BaseDialog.show 后调用：安装 HoverGate/光标，并仅在弹窗内无焦点时延迟补默认焦点。 */
    public static void onModalShown(Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        final View decor = dialog.getWindow().getDecorView();
        if (decor == null) return;
        decor.setOnHoverListener(new HoverGate(decor));
        applyPointerIcon(decor);
        // 延迟 220ms 让 GridFilterDialog(150ms)/PinTextDialog 等既有焦点逻辑先落地，避免抢焦点
        decor.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing() || dialog.getWindow() == null) return;
                View dd = dialog.getWindow().getDecorView();
                if (dd == null || dd.findFocus() != null) return;
                View target = findFirstFocusable(dd);
                if (target != null) requestRealFocus(target);
            }
        }, 220L);
    }

    /** BaseDialog.dismiss 调用：出栈并 post 恢复 trigger，失败回退栈内最近可见可聚焦项。 */
    public static void popModal(Dialog dialog) {
        if (dialog == null) return;
        ModalEntry entry = null;
        for (int i = sModals.size() - 1; i >= 0; i--) {
            if (sModals.get(i).dialogRef.get() == dialog) {
                entry = sModals.remove(i);
                break;
            }
        }
        if (entry == null) return;
        final View trigger = entry.trigger;
        final WeakReference<Activity> ownerRef = entry.activityRef;
        View postTarget = trigger != null && trigger.isAttachedToWindow()
                ? trigger : sDecorRef.get();
        if (postTarget == null) return;
        postTarget.post(new Runnable() {
            @Override
            public void run() {
                if (!sModals.isEmpty()) return; // 仍有更上层弹窗，不抢焦点
                Activity activity = sActivityRef.get();
                // 弹窗所属 Activity 已被新页面替换或回收时，绝不向新页面回焦
                if (activity == null || activity != ownerRef.get()
                        || activity.isFinishing() || activity.getWindow() == null) return;
                View decor = activity.getWindow().getDecorView();
                if (decor == null || decor.findFocus() != null) return; // 系统已恢复底层焦点
                if (trigger != null && trigger.isAttachedToWindow()
                        && trigger.getVisibility() == View.VISIBLE
                        && requestRealFocus(trigger)) {
                    return;
                }
                for (int i = sModals.size() - 1; i >= 0; i--) {
                    View t = sModals.get(i).trigger;
                    if (t != null && t.isAttachedToWindow()
                            && t.getVisibility() == View.VISIBLE
                            && requestRealFocus(t)) {
                        return;
                    }
                }
                View fallback = findFirstFocusable(decor);
                if (fallback != null) requestRealFocus(fallback);
            }
        });
    }

    private static View findFirstFocusable(View view) {
        if (view == null) return null;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findFirstFocusable(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return view.isFocusable() && view.getVisibility() == View.VISIBLE ? view : null;
    }

    // ---------------- 异步回焦锚点 ----------------

    public static void rememberAnchor(RecyclerView rv, int position, String stableKey) {
        FocusAnchor.remember(rv, position, stableKey, false);
    }

    /** S4：显式传入失焦前列表是否持有焦点，避免异步回焦抢走 Tab/按钮/弹窗焦点。 */
    public static void rememberAnchor(RecyclerView rv, int position,
                                      String stableKey, boolean hadFocus) {
        FocusAnchor.remember(rv, position, stableKey, hadFocus);
    }

    public static void restoreAnchor(RecyclerView rv) {
        FocusAnchor.restore(rv);
    }

    // ---------------- Hover 视觉门控 ----------------

    private static final class HoverGate implements View.OnHoverListener {
        private final WeakReference<View> decorRef;

        HoverGate(View decor) {
            decorRef = new WeakReference<View>(decor);
        }

        @Override
        public boolean onHover(View v, MotionEvent event) {
            if (event == null) return false;
            int action = event.getActionMasked();
            float x = event.getRawX();
            float y = event.getRawY();
            boolean jitter = false;

            if (action == MotionEvent.ACTION_HOVER_MOVE) {
                long now = SystemClock.uptimeMillis();
                if (sHoverTime == 0L) {
                    // 首个 Hover 事件仅建立基准坐标，不视为有效位移
                    sHoverX = x;
                    sHoverY = y;
                    sHoverTime = now;
                    jitter = true;
                } else {
                    float dist = (float) Math.hypot(x - sHoverX, y - sHoverY);
                    jitter = dist <= MOVE_THRESHOLD_PX && (now - sHoverTime) <= JITTER_WINDOW_MS;
                    if (!jitter) {
                        sHoverX = x;
                        sHoverY = y;
                        sHoverTime = now;
                        setMode(InputMode.MOUSE_MODE);
                    }
                }
            } else if (action == MotionEvent.ACTION_HOVER_ENTER) {
                sHoverX = x;
                sHoverY = y;
                sHoverTime = SystemClock.uptimeMillis();
                jitter = true;
            } else if (action == MotionEvent.ACTION_HOVER_EXIT) {
                sHoverX = Float.NaN;
                sHoverY = Float.NaN;
                sHoverTime = 0L;
            }

            // DPAD_MODE 或抖动区间：吞掉 ACTION_HOVER_*，只做视觉门控，绝不 requestFocus
            boolean swallow = sMode == InputMode.DPAD_MODE || jitter;
            if (swallow) {
                View decor = decorRef.get();
                if (decor != null) {
                    View hit = hitTest(decor, x, y);
                    // 播放器控制区（含 seekBar）Hover 放行，不全局吞死
                    if (hit != null && isExempt(hit)) return false;
                }
            }
            return swallow;
        }
    }
}
