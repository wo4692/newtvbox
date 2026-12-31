package com.github.tvbox.osc.ui.home;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.github.tvbox.osc.R;

/**
 * 首页快捷行：仅保留「历史 / 搜索 / 收藏」三项。
 */
public final class OwnHomeQuickRow extends LinearLayout {

    public enum Quick {
        HISTORY, SEARCH, FAVORITE
    }

    public interface Listener {
        void onQuick(Quick quick);
    }

    private Listener listener;

    public OwnHomeQuickRow(Context context) {
        super(context);
        build();
    }

    public OwnHomeQuickRow(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        build();
    }

    public OwnHomeQuickRow(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        build();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    private void build() {
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        addButton("历史", R.drawable.icon_history, Quick.HISTORY);
        addButton("搜索", R.drawable.icon_search, Quick.SEARCH);
        addButton("收藏", R.drawable.icon_collect, Quick.FAVORITE);
    }

    private void addButton(String label, int iconRes, final Quick quick) {
        LinearLayout btn = new LinearLayout(getContext());
        btn.setOrientation(HORIZONTAL);
        btn.setGravity(Gravity.CENTER_VERTICAL);
        btn.setBackgroundResource(R.drawable.shape_user_focus);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lp.setMargins(getResources().getDimensionPixelSize(R.dimen.vs_5),
                getResources().getDimensionPixelSize(R.dimen.vs_5),
                getResources().getDimensionPixelSize(R.dimen.vs_5),
                getResources().getDimensionPixelSize(R.dimen.vs_5));
        btn.setLayoutParams(lp);
        int pad = getResources().getDimensionPixelSize(R.dimen.vs_14);
        btn.setPadding(pad, pad, pad, pad);

        ImageView icon = new ImageView(getContext());
        int iconSize = getResources().getDimensionPixelSize(R.dimen.vs_50);
        icon.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
        icon.setImageResource(iconRes);
        icon.setAlpha(0.75f);
        btn.addView(icon);

        TextView text = new TextView(getContext());
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tp.setMarginStart(getResources().getDimensionPixelSize(R.dimen.vs_10));
        text.setLayoutParams(tp);
        text.setText(label);
        text.setTextColor(getResources().getColor(R.color.color_CCFFFFFF));
        text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.ts_28));
        btn.addView(text);

        btn.setOnClickListener(v -> {
            if (listener != null) listener.onQuick(quick);
        });
        addView(btn);
    }
}
