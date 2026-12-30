package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.R;

import org.jetbrains.annotations.NotNull;

/**
 * NEW TVBOX 设置页锁定态的说明面板。
 * <p>
 * 常驻非聚焦、不可触摸：焦点必须留在 llNewTvboxEntry，触摸必须穿透到第一行入口（8 连击解锁前提）。
 */
public class NewTvboxInfoDialog extends BaseDialog {

    public NewTvboxInfoDialog(@NonNull @NotNull Context context) {
        super(context);
        setContentView(R.layout.dialog_new_tvbox_info);
        TextView tvVersion = findViewById(R.id.tvNewTvboxInfoVersion);
        if (tvVersion != null) {
            tvVersion.setText(context.getString(R.string.new_tvbox_info_version, BuildConfig.VERSION_NAME));
        }
    }

    @Override
    protected boolean isNonModalOverlay() {
        // 非模态说明面板：绝不参与 pushModal/popModal，绝不抢焦点
        return true;
    }

    @Override
    public void show() {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (getWindow() != null) {
            getWindow().setFlags(flags, flags);
        }
        super.show();
        // BaseDialog.show() 末尾会 clear FLAG_NOT_FOCUSABLE，此处重新设置以保持焦点与触摸穿透
        if (getWindow() != null) {
            getWindow().setFlags(flags, flags);
        }
    }
}
