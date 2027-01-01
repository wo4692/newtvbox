package com.github.tvbox.osc.ui.dialog;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.util.focus.FocusCoordinator;

import xyz.doikki.videoplayer.util.CutoutUtil;

public class BaseDialog extends Dialog {
    /** 是否由 FocusCoordinator 纳入模态焦点栈（非模态说明面板为 false）。 */
    private boolean modalTracked = false;

    public BaseDialog(@NonNull Context context) {
        super(context, R.style.CustomDialogStyle);
    }

    public BaseDialog(Context context, int customDialogStyle) {
        super(context, customDialogStyle);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        CutoutUtil.adaptCutoutAboveAndroidP(this, true);//设置刘海
        super.onCreate(savedInstanceState);
    }

    /** 非模态、不可聚焦且触摸穿透的说明面板返回 true，绝不参与 pushModal/popModal。 */
    protected boolean isNonModalOverlay() {
        return false;
    }

    /**
     * v3.1.27：链式包装 OnDismissListener，允许 GridFilterDialog / QuickSearchDialog / DescDialog 等
     * 各自 setOnDismissListener 而不覆盖前序监听（焦点恢复 / selectChange 刷新可并存）。
     */
    private DialogInterface.OnDismissListener chainedDismissListener;

    @Override
    public void setOnDismissListener(DialogInterface.OnDismissListener listener) {
        final DialogInterface.OnDismissListener previous = chainedDismissListener;
        chainedDismissListener = new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                if (previous != null) previous.onDismiss(dialog);
                if (listener != null) listener.onDismiss(dialog);
            }
        };
        super.setOnDismissListener(chainedDismissListener);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        FocusCoordinator.onKey(getWindow(), event);
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        // S2：弹窗按钮恢复原生单击；两步确认仅作用于 Activity 窗口，弹窗维持单击，
        // 但 FocusCoordinator 对跨窗口 DOWN/UP 快照做归属校验；弹窗仍由
        // onModalShown 安装 HoverGate/光标策略并由 dispatchKeyEvent 维护 DPAD_MODE
        return super.dispatchTouchEvent(event);
    }

    @Override
    public void show() {
        if (isContextInvalid()) {
            return;
        }
        boolean trackModal = !isNonModalOverlay() && getWindow() != null;
        if (trackModal) {
            Activity activity = getContext() instanceof Activity ? (Activity) getContext() : null;
            FocusCoordinator.pushModal(FocusCoordinator.currentFocus(activity), this);
        }
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        super.show();
        hideSysBar();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        if (trackModal) {
            modalTracked = true;
            FocusCoordinator.onModalShown(this);
        }
    }

    @Override
    public void dismiss() {
        if (modalTracked) {
            modalTracked = false;
            FocusCoordinator.popModal(this);
        }
        super.dismiss();
    }

    private boolean isContextInvalid() {
        Context context = getContext();
        if (!(context instanceof Activity)) {
            return false;
        }
        Activity activity = (Activity) context;
        return activity.isFinishing()
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && activity.isDestroyed());
    }

    private void hideSysBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            int uiOptions = getWindow().getDecorView().getSystemUiVisibility();
            uiOptions |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
            uiOptions |= View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            uiOptions |= View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            uiOptions |= View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
            uiOptions |= View.SYSTEM_UI_FLAG_FULLSCREEN;
            uiOptions |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            getWindow().getDecorView().setSystemUiVisibility(uiOptions);
        }
    }
}
