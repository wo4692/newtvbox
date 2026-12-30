package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.util.update.UpdateChecker;

import org.jetbrains.annotations.NotNull;

/**
 * v3.1.28：关于弹窗内的「检查更新」对话框，纳入 {@code BaseDialog} / {@code FocusCoordinator}
 * 模态焦点栈。只检查版本并提示，不下载 APK、不调起安装、不新增权限、不新增任何外链跳转。
 */
public class UpdateDialog extends BaseDialog {

    private final Runnable onClosed;
    private TextView tvStatus;
    private TextView btnCheck;
    private TextView btnClose;
    private boolean checking;
    private int generation;

    public UpdateDialog(@NonNull @NotNull Context context) {
        this(context, null);
    }

    public UpdateDialog(@NonNull @NotNull Context context, Runnable onClosed) {
        super(context);
        this.onClosed = onClosed;
        setContentView(R.layout.dialog_update);

        TextView tvCurrent = findViewById(R.id.tvUpdateCurrentVersion);
        if (tvCurrent != null) {
            tvCurrent.setText(getContext().getString(R.string.update_current_version,
                    BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        }
        tvStatus = findViewById(R.id.tvUpdateStatus);
        btnCheck = findViewById(R.id.btnUpdateCheck);
        btnClose = findViewById(R.id.btnUpdateClose);

        if (btnCheck != null) {
            btnCheck.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 用户主动点击「检查更新 / 重试」→ 强制刷新，跳过成功缓存
                    beginCheck(true);
                }
            });
        }
        if (btnClose != null) {
            btnClose.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dismiss();
                }
            });
        }
        setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                generation++;
                checking = false;
                if (onClosed != null) PinConfig.MAIN.post(onClosed);
            }
        });
    }

    @Override
    public void show() {
        super.show();
        beginCheck(false);
    }

    /** 立即显示「正在检查…」并禁用重复触发；结果由后台线程回调主线程更新。 */
    private void beginCheck(boolean force) {
        if (checking || !isShowing()) return;
        if (tvStatus == null || btnCheck == null) return;
        // S3：禁用前若焦点在检查按钮上，先移焦至始终可用的「关闭」，避免焦点空窗；
        // 且布局中「关闭」排在「检查更新」之前，首个可聚焦项始终可用。
        if (btnCheck.hasFocus() && btnClose != null) {
            btnClose.requestFocus();
        }
        checking = true;
        btnCheck.setEnabled(false);
        btnCheck.setText(R.string.update_checking);
        tvStatus.setText(R.string.update_checking);
        final int gen = ++generation;
        UpdateChecker.checkAsync(getContext(), force, new UpdateChecker.Callback() {
            @Override
            public void onResult(UpdateChecker.CheckResult result) {
                if (gen != generation || !isShowing()) return;
                checking = false;
                btnCheck.setEnabled(true);
                if (result == null || result.state == UpdateChecker.State.FAILED) {
                    tvStatus.setText(R.string.update_check_failed);
                    btnCheck.setText(R.string.update_retry_button);
                    return;
                }
                btnCheck.setText(R.string.update_check_button);
                if (result.state == UpdateChecker.State.NEW_VERSION) {
                    tvStatus.setText(getContext().getString(R.string.update_new_version,
                            result.remoteVersionName));
                } else {
                    tvStatus.setText(R.string.update_up_to_date);
                }
            }
        });
    }
}
