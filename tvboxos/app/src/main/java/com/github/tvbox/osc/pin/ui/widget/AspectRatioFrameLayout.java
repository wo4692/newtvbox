package com.github.tvbox.osc.pin.ui.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/**
 * 固定宽高比容器（默认 16:9）：以宽定高，用于详情页左栏海报/横图区域。
 * 有横图时满铺（CENTER_CROP），只有竖版海报时由子 ImageView 用 FIT_CENTER 完整显示。
 */
public class AspectRatioFrameLayout extends FrameLayout {

    /** width / height，默认 16:9。 */
    private float ratio = 16f / 9f;

    public AspectRatioFrameLayout(Context context) {
        super(context);
    }

    public AspectRatioFrameLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AspectRatioFrameLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setRatio(float widthOverHeight) {
        if (widthOverHeight > 0f) {
            this.ratio = widthOverHeight;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width;
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            width = getDefaultSize(0, widthMeasureSpec);
        } else {
            width = MeasureSpec.getSize(widthMeasureSpec);
        }
        if (width <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        int height = Math.round(width / ratio);
        int exactWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        int exactHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        super.onMeasure(exactWidth, exactHeight);
        setMeasuredDimension(width, height);
    }
}
