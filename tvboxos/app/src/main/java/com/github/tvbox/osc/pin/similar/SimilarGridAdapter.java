package com.github.tvbox.osc.pin.similar;

import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.focus.FocusAnchor;

import java.util.ArrayList;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * 相似影片 5 列海报网格适配器（v3.1.36）。
 *
 * <p>复用 {@code shape_user_focus} 焦点框；海报统一 w500 + 评分角标 + 单行片名；
 * 焦点锚点以 {@code sim|abs(id)|workType} 作为稳定 key。长按不拦截。</p>
 */
public class SimilarGridAdapter extends BaseQuickAdapter<SimilarCard, BaseViewHolder> {

    public static final int COLUMNS = 5;

    public interface Listener {
        void onSimilarClick(SimilarCard card);
    }

    private Listener listener;

    public SimilarGridAdapter() {
        super(R.layout.item_similar_card, new ArrayList<SimilarCard>());
        // 稳定 key：sim|abs(id)|workType，供 FocusAnchor 异步刷新回焦
        FocusAnchor.setKeyExtractor(this, new FocusAnchor.KeyExtractor() {
            @Override
            public String keyOf(Object item, int position, View focusedView) {
                return item instanceof SimilarCard ? ((SimilarCard) item).anchorKey() : null;
            }
        });
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    protected void convert(BaseViewHolder helper, final SimilarCard card) {
        if (card == null) return;
        View root = helper.itemView;
        String title = card.displayTitle();

        TextView tvTitle = helper.getView(R.id.tvSimilarTitle);
        tvTitle.setText(title);

        TextView tvRating = helper.getView(R.id.tvSimilarRating);
        String rating = card.displayScore();
        if (TextUtils.isEmpty(rating)) {
            tvRating.setVisibility(View.GONE);
            tvRating.setText("");
        } else {
            tvRating.setVisibility(View.VISIBLE);
            tvRating.setText(rating);
        }

        TextView tvYear = helper.getView(R.id.tvSimilarYear);
        if (card.year > 0) {
            tvYear.setVisibility(View.VISIBLE);
            tvYear.setText(String.valueOf(card.year));
        } else {
            tvYear.setVisibility(View.GONE);
            tvYear.setText("");
        }

        ImageView poster = helper.getView(R.id.ivSimilarPoster);
        int w = AutoSizeUtils.mm2px(poster.getContext(), 84);
        int h = AutoSizeUtils.mm2px(poster.getContext(), 126);
        PosterResolver.loadCard(card.poster, "", "", poster, 6, w, h, title);

        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                if (listener != null) listener.onSimilarClick(card);
            }
        });
    }
}
