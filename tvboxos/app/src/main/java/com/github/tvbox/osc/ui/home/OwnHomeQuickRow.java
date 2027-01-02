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
 * 首页快捷行：默认按用户实拍图展示 9 项「历史 / 直播 / 搜索 / 配置 / 线路 / 本地 / 收藏 / 推送 / 设置」。
 * 直播仅跳转 {@code LivePlayActivity}，不内置任何直播源地址。
 */
public final class OwnHomeQuickRow extends LinearLayout {

    public enum Quick {
        HISTORY, LIVE, SEARCH, CONFIG, LINE, LOCAL, FAVORITE, PUSH, SETTING
    }

    public interface Listener {
        void onQuick(Quick quick);
    }

    private static final Quick[] DEFAULT_QUICKS = {
            Quick.HISTORY, Quick.LIVE, Quick.SEARCH, Quick.CONFIG, Quick.LINE,
            Quick.LOCAL, Quick.FAVORITE, Quick.PUSH, Quick.SETTING
    };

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

    /** 按需配置快捷按钮（空参数回落默认 9 项），顺序与图标一一对应。 */
    public void setQuicks(Quick... quicks) {
        removeAllViews();
        Quick[] items = (quicks == null || quicks.length == 0) ? DEFAULT_QUICKS : quicks;
        for (Quick quick : items) {
            if (quick == null) continue;
            switch (quick) {
                case HISTORY:
                    addButton("历史", R.drawable.icon_history, quick);
                    break;
                case LIVE:
                    addButton("直播", R.drawable.icon_live, quick);
                    break;
                case SEARCH:
                    addButton("搜索", R.drawable.icon_search, quick);
                    break;
                case CONFIG:
                    addButton("配置", R.drawable.icon_config, quick);
                    break;
                case LINE:
                    addButton("线路", R.drawable.icon_line, quick);
                    break;
                case LOCAL:
                    addButton("本地", R.drawable.icon_local, quick);
                    break;
                case FAVORITE:
                    addButton("收藏", R.drawable.icon_collect, quick);
                    break;
                case PUSH:
                    addButton("推送", R.drawable.icon_push, quick);
                    break;
                case SETTING:
                    addButton("设置", R.drawable.icon_setting, quick);
                    break;
                default:
                    break;
            }
        }
    }

    /** 对齐纵向焦点链：快捷行按上键回到顶部主导航行。 */
    public void setNextFocusUp(int viewId) {
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).setNextFocusUpId(viewId);
        }
    }

    /** 对齐纵向焦点链：快捷行按下键进入内容网格（自有首页 ownGridView / 站源主页 mGridView）。 */
    public void setNextFocusDown(int viewId) {
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).setNextFocusDownId(viewId);
        }
    }

    private void build() {
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setQuicks(DEFAULT_QUICKS);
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
        int iconSize = getResources().getDimensionPixelSize(R.dimen.vs_30);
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
