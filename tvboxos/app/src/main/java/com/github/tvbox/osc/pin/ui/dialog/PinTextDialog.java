package com.github.tvbox.osc.pin.ui.dialog;

import android.content.Context;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.ui.dialog.BaseDialog;

/**
 * 通用文本输入对话框（片库地址 / TMDB 地址 / TMDB 密钥）。
 */
public class PinTextDialog extends BaseDialog {

    public interface OnSave {
        /**
         * @return true 表示已保存（关闭弹窗）；false 表示校验失败（保留弹窗，用户可修改）
         */
        boolean onSave(String text);
    }

    private final EditText input;
    private OnSave onSave;

    public PinTextDialog(@NonNull Context context, String title, String hint, String value, boolean password) {
        super(context);
        setContentView(R.layout.dialog_pin_text);
        setCanceledOnTouchOutside(true);
        TextView tvTitle = findViewById(R.id.tvPinDialogTitle);
        TextView tvHint = findViewById(R.id.tvPinDialogHint);
        input = findViewById(R.id.etPinDialog);
        View save = findViewById(R.id.tvPinDialogSave);
        View cancel = findViewById(R.id.tvPinDialogCancel);

        tvTitle.setText(title == null ? "" : title);
        if (TextUtils.isEmpty(hint)) {
            tvHint.setVisibility(View.GONE);
        } else {
            tvHint.setVisibility(View.VISIBLE);
            tvHint.setText(hint);
        }
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | (password ? android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                : android.text.InputType.TYPE_TEXT_VARIATION_URI));
        input.setText(value == null ? "" : value);
        input.setSelection(input.getText().length());
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    submit();
                    return true;
                }
                return false;
            }
        });

        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                submit();
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        input.requestFocus();
        input.post(new Runnable() {
            @Override
            public void run() {
                showIme();
            }
        });
    }

    public void setOnSave(OnSave listener) {
        this.onSave = listener;
    }

    private void submit() {
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        boolean handled = true;
        if (onSave != null) handled = onSave.onSave(text);
        // 审查 I11：校验失败（返回 false）时保留弹窗，不丢输入
        if (handled) {
            hideIme();
            dismiss();
        }
    }

    private void showIme() {
        try {
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        } catch (Throwable ignored) {
        }
    }

    private void hideIme() {
        try {
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
    }
}
