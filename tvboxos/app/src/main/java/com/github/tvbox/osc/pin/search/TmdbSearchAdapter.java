package com.github.tvbox.osc.pin.search;

import android.content.Context;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseMultiItemQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.chad.library.adapter.base.entity.MultiItemEntity;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.8 TMDB 直搜结果适配器（垂直行列表）：
 * <ul>
 *   <li>{@code TYPE_HEADER}：搜索摘要独占一行（全宽、单行省略）；</li>
 *   <li>{@code TYPE_SECTION}：「影人」/「影视」分区标题独占一行（与摘要同字号）；</li>
 *   <li>{@code TYPE_PERSON_ROW}：影人区一行，7 个等宽槽位放影人卡（头像与海报同尺寸，图片下只写人名）；</li>
 *   <li>{@code TYPE_VIDEO_ROW}：影视区每行一个条目，7 个等宽槽位放海报卡（最后一行不足 7 张时槽位留空）。</li>
 * </ul>
 * 每行内的卡片可聚焦；方向键导航（列对齐、分区切换、边界拦截）由 {@link Listener#onCardKey} 交给控制器处理。
 */
public class TmdbSearchAdapter extends BaseMultiItemQuickAdapter<TmdbSearchAdapter.Row, BaseViewHolder> {

    public static final int TYPE_HEADER = 0;
    public static final int TYPE_SECTION = 1;
    public static final int TYPE_PERSON_ROW = 2;
    public static final int TYPE_VIDEO_ROW = 3;

    /** 每行槽位数 = 影视网格列数。 */
    public static final int ROW_COLUMNS = 7;

    /** 卡片交互与方向键导航回调。 */
    public interface Listener {
        void onPersonClick(TmdbPerson.Item person);

        void onVideoClick(TmdbVideoItem video);

        /**
         * 行内卡片按键导航。
         *
         * @param card       当前焦点卡片
         * @param keyCode    按键码
         * @param event      按键事件
         * @param column     卡片在本行中的列下标（0 起）
         * @param personCard 是否影人卡
         * @param rowCount   本行实际卡片数量（用于右边界判断）
         * @return true 表示已消费，不再交给系统焦点查找
         */
        boolean onCardKey(View card, int keyCode, KeyEvent event, int column, boolean personCard, int rowCount);
    }

    /** 列表中的一行：摘要 / 分区标题 / 影人行 / 影视行。 */
    public static final class Row implements MultiItemEntity {
        public final int type;
        public final String text;
        public final List<TmdbPerson.Item> persons;
        public final List<TmdbVideoItem> videos;

        private Row(int type, String text, List<TmdbPerson.Item> persons, List<TmdbVideoItem> videos) {
            this.type = type;
            this.text = text == null ? "" : text;
            this.persons = persons;
            this.videos = videos;
        }

        public static Row header(String text) {
            return new Row(TYPE_HEADER, text, null, null);
        }

        public static Row section(String text) {
            return new Row(TYPE_SECTION, text, null, null);
        }

        public static Row personRow(List<TmdbPerson.Item> persons) {
            return new Row(TYPE_PERSON_ROW, null, persons, null);
        }

        public static Row videoRow(List<TmdbVideoItem> videos) {
            return new Row(TYPE_VIDEO_ROW, null, null, videos);
        }

        @Override
        public int getItemType() {
            return type;
        }
    }

    private final Listener listener;

    public TmdbSearchAdapter(Listener listener) {
        super(new ArrayList<Row>());
        this.listener = listener;
        addItemType(TYPE_HEADER, R.layout.item_tmdb_search_header);
        addItemType(TYPE_SECTION, R.layout.item_tmdb_section_header);
        addItemType(TYPE_PERSON_ROW, R.layout.item_tmdb_person_row);
        addItemType(TYPE_VIDEO_ROW, R.layout.item_tmdb_video_row);
    }

    /**
     * 构建结果行：搜索摘要 →（有影人时）影人标题 + 影人行 →（有影视时）影视标题 + 每 7 部一行的影视行。
     */
    public static List<Row> buildRows(String header, List<TmdbPerson.Item> persons, List<TmdbVideoItem> videos) {
        List<Row> rows = new ArrayList<Row>();
        if (!TextUtils.isEmpty(header)) rows.add(Row.header(header));
        if (persons != null && !persons.isEmpty()) {
            rows.add(Row.section("影人"));
            List<TmdbPerson.Item> top = new ArrayList<TmdbPerson.Item>();
            for (TmdbPerson.Item p : persons) {
                if (p == null) continue;
                if (top.size() >= ROW_COLUMNS) break;
                top.add(p);
            }
            if (!top.isEmpty()) rows.add(Row.personRow(top));
        }
        if (videos != null && !videos.isEmpty()) {
            rows.add(Row.section("影视"));
            List<TmdbVideoItem> chunk = new ArrayList<TmdbVideoItem>();
            for (TmdbVideoItem v : videos) {
                if (v == null) continue;
                chunk.add(v);
                if (chunk.size() == ROW_COLUMNS) {
                    rows.add(Row.videoRow(new ArrayList<TmdbVideoItem>(chunk)));
                    chunk.clear();
                }
            }
            if (!chunk.isEmpty()) rows.add(Row.videoRow(new ArrayList<TmdbVideoItem>(chunk)));
        }
        return rows;
    }

    /** 影人行所在位置（无则 -1）。 */
    public int personRowPosition() {
        List<Row> data = getData();
        for (int i = 0; i < data.size(); i++) {
            if (data.get(i).type == TYPE_PERSON_ROW) return i;
        }
        return -1;
    }

    /** 第一个影视行所在位置（无则 -1）。 */
    public int firstVideoRowPosition() {
        List<Row> data = getData();
        for (int i = 0; i < data.size(); i++) {
            if (data.get(i).type == TYPE_VIDEO_ROW) return i;
        }
        return -1;
    }

    /** 第一个可聚焦行（影人行优先，其次首个影视行；无则 -1）。 */
    public int firstFocusableRowPosition() {
        int p = personRowPosition();
        if (p >= 0) return p;
        return firstVideoRowPosition();
    }

    @Override
    protected void convert(BaseViewHolder helper, Row row) {
        if (row == null) return;
        switch (row.type) {
            case TYPE_HEADER:
                helper.setText(R.id.tvSearchHeader, row.text);
                break;
            case TYPE_SECTION:
                helper.setText(R.id.tvSearchSection, row.text);
                break;
            case TYPE_PERSON_ROW:
                bindPersonRow(helper.itemView, row);
                break;
            case TYPE_VIDEO_ROW:
                bindVideoRow(helper.itemView, row);
                break;
            default:
                break;
        }
    }

    private void bindPersonRow(View rowView, Row row) {
        if (!(rowView instanceof LinearLayout)) return;
        LinearLayout slots = (LinearLayout) rowView;
        ensureSlots(slots);
        List<TmdbPerson.Item> list = row.persons == null ? new ArrayList<TmdbPerson.Item>() : row.persons;
        final int count = Math.min(list.size(), ROW_COLUMNS);
        Context ctx = slots.getContext();
        LayoutInflater inflater = LayoutInflater.from(ctx);
        for (int i = 0; i < ROW_COLUMNS; i++) {
            FrameLayout slot = (FrameLayout) slots.getChildAt(i);
            slot.removeAllViews();
            if (i >= count) continue;
            TmdbPerson.Item item = list.get(i);
            if (item == null) continue;
            View card = inflater.inflate(R.layout.item_tmdb_person_card, slot, false);
            bindPersonCard(card, item, i, count);
            slot.addView(card);
        }
    }

    private void bindVideoRow(View rowView, Row row) {
        if (!(rowView instanceof LinearLayout)) return;
        LinearLayout slots = (LinearLayout) rowView;
        ensureSlots(slots);
        List<TmdbVideoItem> list = row.videos == null ? new ArrayList<TmdbVideoItem>() : row.videos;
        final int count = Math.min(list.size(), ROW_COLUMNS);
        Context ctx = slots.getContext();
        LayoutInflater inflater = LayoutInflater.from(ctx);
        for (int i = 0; i < ROW_COLUMNS; i++) {
            FrameLayout slot = (FrameLayout) slots.getChildAt(i);
            slot.removeAllViews();
            if (i >= count) continue;
            TmdbVideoItem item = list.get(i);
            if (item == null) continue;
            View card = inflater.inflate(R.layout.item_tmdb_search_video, slot, false);
            bindVideoCard(card, item, i, count);
            slot.addView(card);
        }
    }

    /** 首次绑定给行容器创建 7 个等宽槽位（之后复用）。 */
    private static void ensureSlots(LinearLayout slots) {
        if (slots.getChildCount() == ROW_COLUMNS) return;
        slots.removeAllViews();
        Context ctx = slots.getContext();
        int gap = AutoSizeUtils.mm2px(ctx, 4);
        for (int i = 0; i < ROW_COLUMNS; i++) {
            FrameLayout slot = new FrameLayout(ctx);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = gap;
            lp.rightMargin = gap;
            slot.setLayoutParams(lp);
            slot.setFocusable(false);
            slot.setClipChildren(false);
            slot.setClipToPadding(false);
            slots.addView(slot);
        }
    }

    private void bindPersonCard(final View card, final TmdbPerson.Item item, final int column, final int rowCount) {
        final String name = item.pickName();
        TextView tvName = card.findViewById(R.id.tvPersonName);
        tvName.setText(name);

        ImageView avatar = card.findViewById(R.id.ivPersonAvatar);
        // 与影视海报同尺寸：列宽满铺 × vs_240（2:3 FIT_CENTER 不裁切）
        int w = AutoSizeUtils.mm2px(card.getContext(), 160);
        int h = AutoSizeUtils.mm2px(card.getContext(), 240);
        if (!TextUtils.isEmpty(item.profilePath)) {
            ImgUtil.load(PinConfig.IMG_POSTER + item.profilePath, avatar, 6, w, h, name,
                    ImageView.ScaleType.FIT_CENTER);
        } else {
            avatar.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ImgUtil.load("", avatar, 6, w, h, name, ImageView.ScaleType.FIT_CENTER);
        }

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                if (listener != null) listener.onPersonClick(item);
            }
        });
        card.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                return listener != null && listener.onCardKey(card, keyCode, event, column, true, rowCount);
            }
        });
    }

    private void bindVideoCard(final View card, final TmdbVideoItem item, final int column, final int rowCount) {
        final String title = TextUtils.isEmpty(item.title) ? item.originalTitle : item.title;
        TextView tvTitle = card.findViewById(R.id.tvVideoTitle);
        tvTitle.setText(title);
        TextView tvType = card.findViewById(R.id.tvVideoType);
        tvType.setText(item.typeLabel());

        TextView tvYear = card.findViewById(R.id.tvVideoYear);
        if (item.year > 0) {
            tvYear.setText(String.valueOf(item.year));
            tvYear.setVisibility(View.VISIBLE);
        } else {
            tvYear.setText("");
            tvYear.setVisibility(View.GONE);
        }

        TextView tvRating = card.findViewById(R.id.tvVideoRating);
        if (item.voteAvg > 0) {
            tvRating.setText(String.format(Locale.ROOT, "%.1f", item.voteAvg));
            tvRating.setVisibility(View.VISIBLE);
        } else {
            tvRating.setText("");
            tvRating.setVisibility(View.GONE);
        }

        ImageView poster = card.findViewById(R.id.ivPoster);
        int w = AutoSizeUtils.mm2px(card.getContext(), 160);
        int h = AutoSizeUtils.mm2px(card.getContext(), 240);
        if (!TextUtils.isEmpty(item.posterPath)) {
            ImgUtil.load(PinConfig.IMG_POSTER + item.posterPath, poster, 6, w, h, title,
                    ImageView.ScaleType.FIT_CENTER);
        } else {
            poster.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ImgUtil.load("", poster, 6, w, h, title, ImageView.ScaleType.FIT_CENTER);
        }

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                if (listener != null) listener.onVideoClick(item);
            }
        });
        card.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                return listener != null && listener.onCardKey(card, keyCode, event, column, false, rowCount);
            }
        });
    }
}
