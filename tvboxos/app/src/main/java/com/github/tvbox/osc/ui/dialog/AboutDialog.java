package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.R;

import org.jetbrains.annotations.NotNull;

public class AboutDialog extends BaseDialog {

    public AboutDialog(@NonNull @NotNull Context context) {
        super(context);
        setContentView(R.layout.dialog_about);
        TextView tvVersion = findViewById(R.id.tvAboutVersion);
        if (tvVersion != null) {
            tvVersion.setText(context.getString(R.string.about_version, BuildConfig.VERSION_NAME));
        }
        // v3.1.28：检查更新入口仅存在于「关于」弹窗内；保持本弹窗打开，
        // UpdateDialog dismiss 后焦点回到本按钮，本弹窗关闭时由 FocusCoordinator 恢复 llAbout 焦点。
        final View btnCheckUpdate = findViewById(R.id.btnAboutCheckUpdate);
        if (btnCheckUpdate != null) {
            btnCheckUpdate.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    UpdateDialog updateDialog = new UpdateDialog(getContext(), new Runnable() {
                        @Override
                        public void run() {
                            if (!btnCheckUpdate.requestFocus()) {
                                btnCheckUpdate.requestFocusFromTouch();
                            }
                        }
                    });
                    updateDialog.show();
                }
            });
        }
    }
}
