package com.github.tvbox.osc.pin.ui.adapter;

import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.health.SourceHealth;
import com.github.tvbox.osc.pin.match.ChannelEntry;
import com.github.tvbox.osc.pin.match.PinTitleMatch;

import java.util.ArrayList;

/**
 * 右栏「播放源」列表适配器（显示中频道的匹配结果）。
 *
 * <p>v3.1.32：新增「折叠行」viewType（{@code TYPE_FOLD} → {@code item_work_channel_fold}），
 * 并在普通行上渲染健康度状态（检测中 / 不可用 / 未确认 / 可用），FAILED 默认由页面折叠、
 * UNKNOWN 保留展示；展开后的不可用片源置灰（点击只重测该条）。</p>
 */
public class PinChannelAdapter extends BaseQuickAdapter<ChannelEntry, BaseViewHolder> {

    /** v3.1.32：普通片源行。 */
    public static final int TYPE_CHANNEL = 0;
    /** v3.1.32：「已折叠 N 个不可用片源 · 点击展开并重测」折叠行。 */
    public static final int TYPE_FOLD = 1;

    public PinChannelAdapter() {
        super(R.layout.item_work_channel, new ArrayList<ChannelEntry>());
    }

    @Override
    protected int getDefItemViewType(int position) {
        ChannelEntry item = itemAt(position);
        return item != null && item.foldRow ? TYPE_FOLD : TYPE_CHANNEL;
    }

    @Override
    protected BaseViewHolder onCreateDefViewHolder(ViewGroup parent, int viewType) {
        if (viewType == TYPE_FOLD) {
            return createBaseViewHolder(parent, R.layout.item_work_channel_fold);
        }
        return createBaseViewHolder(parent, R.layout.item_work_channel);
    }

    private ChannelEntry itemAt(int position) {
        try {
            if (position < 0 || position >= getData().size()) return null;
            return getData().get(position);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    protected void convert(BaseViewHolder helper, ChannelEntry item) {
        if (item == null) return;
        if (item.foldRow) {
            convertFold(helper, item);
            return;
        }
        helper.setText(R.id.tvChannelName, item.displayName());
        StringBuilder note = new StringBuilder();
        // v3.1.32：健康度原因前置（检测失败/未确认的具体证据），避免单行省略把它截掉
        if (!TextUtils.isEmpty(item.healthReason)) note.append(item.healthReason);
        // v3.1.26 M4：右栏明确标注候选年份（1960 / 2001 / 年份未知），seed 项已由 matcher 同步 vodYear
        int showYear = item.vodYear > 0 ? item.vodYear : (item.seed ? item.year : 0);
        // v3.1.29 M5：GRAY 风险提示前置，避免 tvChannelNote 单行省略把提示截断（行高/焦点框不变）
        boolean grayUnknown = showYear <= 0 && !item.seed
                && item.confidence == PinTitleMatch.CONF_GRAY;
        if (grayUnknown) {
            if (note.length() > 0) note.append("  ");
            note.append("年份未知·可能非此版本");
        }
        if (!TextUtils.isEmpty(item.vodName)) {
            if (note.length() > 0) note.append("  ");
            note.append(item.vodName);
        }
        String yearText = showYear > 0 ? String.valueOf(showYear)
                : (item.seed || grayUnknown ? "" : "年份未知");
        if (!TextUtils.isEmpty(yearText)) {
            if (note.length() > 0) note.append("  ");
            note.append(yearText);
        }
        if (item.bound) {
            if (note.length() > 0) note.append("  ·  ");
            note.append("已绑定");
        }
        if (!TextUtils.isEmpty(item.note)) {
            if (note.length() > 0) note.append("  ·  ");
            note.append(item.note);
        }
        if (TextUtils.isEmpty(note.toString())) note.append(item.seed ? "带入片源" : "已匹配");
        helper.setText(R.id.tvChannelNote, note.toString());
        String badge = item.badge == null ? "" : item.badge.trim();
        helper.setText(R.id.tvChannelBadge, badge);
        helper.getView(R.id.tvChannelBadge).setVisibility(TextUtils.isEmpty(badge) ? View.GONE : View.VISIBLE);

        // v3.1.32：展开后的不可用片源置灰（仅文字降透明度，焦点框保持原样）
        float alpha = item.demoted ? 0.55f : 1f;
        View nameView = helper.getView(R.id.tvChannelName);
        View noteView = helper.getView(R.id.tvChannelNote);
        if (nameView != null) nameView.setAlpha(alpha);
        if (noteView != null) noteView.setAlpha(alpha);

        applyHealthArrow(helper.getView(R.id.tvChannelArrow), item);
    }

    /** v3.1.32：tvChannelArrow 复用为健康度状态位（检测中 / 不可用 / 未确认 / 可用箭头）。 */
    private void applyHealthArrow(TextView arrow, ChannelEntry item) {
        if (arrow == null) return;
        String text;
        boolean statusWord = true;
        switch (item.healthState) {
            case SourceHealth.TESTING:
                text = arrow.getResources().getString(R.string.pin_health_testing);
                break;
            case SourceHealth.FAILED:
                text = arrow.getResources().getString(R.string.pin_health_unavailable);
                break;
            case SourceHealth.UNKNOWN:
                text = arrow.getResources().getString(R.string.pin_health_unknown);
                break;
            default:
                // PENDING / OK：沿用原有箭头（seed 用 ▶，其余 >）
                text = item.seed ? "▶" : ">";
                statusWord = false;
                break;
        }
        arrow.setText(text);
        float size = arrow.getResources().getDimension(statusWord ? R.dimen.ts_18 : R.dimen.ts_26);
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        int color = item.healthState == SourceHealth.FAILED
                ? arrow.getResources().getColor(R.color.color_BBFFFFFF)
                : arrow.getResources().getColor(R.color.color_FFFFFF);
        arrow.setTextColor(color);
    }

    /** v3.1.32：折叠行（不可用片源默认折叠，点击展开并重测）。 */
    private void convertFold(BaseViewHolder helper, ChannelEntry item) {
        int count = Math.max(0, item.foldCount);
        helper.setText(R.id.tvFoldTitle, mContext.getString(R.string.pin_health_fold_row, count));
        helper.setText(R.id.tvFoldArrow, ">");
    }
}
