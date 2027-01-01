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
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.image.PosterResolver;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;
import java.util.List;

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
    /** v3.1.19：原版源站搜索分区卡片行（横向 7 卡，卡片为原版 Movie.Video）。 */
    public static final int TYPE_SOURCE_ROW = 4;
    /** v3.1.19：原版源站搜索分区状态行（分区标题 / 搜索进度 / 空态）。 */
    public static final int TYPE_SOURCE_STATUS = 5;

    /** 每行槽位数 = 影视网格列数。 */
    public static final int ROW_COLUMNS = 7;

    /** 卡片交互与方向键导航回调。 */
    public interface Listener {
        void onPersonClick(TmdbPerson.Item person);

        void onVideoClick(TmdbVideoItem video);

        /** v3.1.19：原版源站搜索卡片点击 → 直接用 sourceKey + id 开原版详情页。 */
        void onSourceClick(Movie.Video video, String sourceKey);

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

    /** 列表中的一行：摘要 / 分区标题 / 影人行 / 影视行 / 源站卡片行 / 源站状态行。 */
    public static final class Row implements MultiItemEntity {
        public final int type;
        public final String text;
        public final List<TmdbPerson.Item> persons;
        public final List<TmdbVideoItem> videos;
        /** v3.1.19：源站卡片行的条目（原版 Movie.Video）。 */
        public final List<Movie.Video> sourceVideos;
        /** v3.1.19：源站卡片行所属的源 key。 */
        public final String sourceKey;

        private Row(int type, String text, List<TmdbPerson.Item> persons, List<TmdbVideoItem> videos) {
            this(type, text, persons, videos, null, "");
        }

        private Row(int type, String text, List<TmdbPerson.Item> persons, List<TmdbVideoItem> videos,
                   List<Movie.Video> sourceVideos, String sourceKey) {
            this.type = type;
            this.text = text == null ? "" : text;
            this.persons = persons;
            this.videos = videos;
            this.sourceVideos = sourceVideos;
            this.sourceKey = sourceKey == null ? "" : sourceKey;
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

        /** v3.1.19：源站卡片行（最多 {@link #ROW_COLUMNS} 张卡）。 */
        public static Row sourceRow(List<Movie.Video> items, String sourceKey) {
            return new Row(TYPE_SOURCE_ROW, null, null, null, items, sourceKey);
        }

        /** v3.1.19：源站分区状态行（分区标题 / 进度 / 空态）。 */
        public static Row sourceStatus(String text) {
            return new Row(TYPE_SOURCE_STATUS, text, null, null);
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
        // v3.1.19：源站卡片行复用影视行槽位布局（slot → childAt(0) 层级不变，焦点导航可复用）
        addItemType(TYPE_SOURCE_ROW, R.layout.item_tmdb_video_row);
        // v3.1.19：源站分区状态行复用分区标题布局（不可聚焦）
        addItemType(TYPE_SOURCE_STATUS, R.layout.item_tmdb_section_header);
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

    /** v3.1.19：第一个源站卡片行所在位置（无则 -1）。 */
    public int firstSourceRowPosition() {
        List<Row> data = getData();
        for (int i = 0; i < data.size(); i++) {
            if (data.get(i).type == TYPE_SOURCE_ROW) return i;
        }
        return -1;
    }

    /** 指定位置是否是源站卡片行。 */
    public boolean isSourceRow(int position) {
        List<Row> data = getData();
        return position >= 0 && position < data.size() && data.get(position).type == TYPE_SOURCE_ROW;
    }

    /** 第一个可聚焦行（影人行优先，其次首个影视行，再其次源站卡片行；无则 -1）。 */
    public int firstFocusableRowPosition() {
        int p = personRowPosition();
        if (p >= 0) return p;
        int v = firstVideoRowPosition();
        if (v >= 0) return v;
        return firstSourceRowPosition();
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
            // v3.1.19：源站分区状态行（分区标题 / 进度 / 空态）与卡片行
            case TYPE_SOURCE_STATUS:
                helper.setText(R.id.tvSearchSection, row.text);
                break;
            case TYPE_SOURCE_ROW:
                bindSourceRow(helper.itemView, row);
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
            // v3.1.40：搜索页卡片统一为榜单卡同款展示体（item_pin_card）
            View card = inflater.inflate(R.layout.item_pin_card, slot, false);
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
            // v3.1.40：搜索页卡片统一为榜单卡同款展示体（item_pin_card）
            View card = inflater.inflate(R.layout.item_pin_card, slot, false);
            bindVideoCard(card, item, i, count);
            slot.addView(card);
        }
    }

    /** v3.1.19：绑定源站搜索卡片行（结构与影视行一致：7 个槽位，slot 内第 0 个子 View 即卡片）。 */
    private void bindSourceRow(View rowView, Row row) {
        if (!(rowView instanceof LinearLayout)) return;
        LinearLayout slots = (LinearLayout) rowView;
        ensureSlots(slots);
        List<Movie.Video> list = row.sourceVideos == null
                ? new ArrayList<Movie.Video>() : row.sourceVideos;
        final int count = Math.min(list.size(), ROW_COLUMNS);
        final String sourceKey = row.sourceKey;
        Context ctx = slots.getContext();
        LayoutInflater inflater = LayoutInflater.from(ctx);
        for (int i = 0; i < ROW_COLUMNS; i++) {
            FrameLayout slot = (FrameLayout) slots.getChildAt(i);
            slot.removeAllViews();
            if (i >= count) continue;
            Movie.Video item = list.get(i);
            if (item == null) continue;
            View card = inflater.inflate(R.layout.item_tmdb_source_card, slot, false);
            bindSourceCard(card, item, sourceKey, i, count);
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
        // v3.1.40：影人卡与影视卡统一为 item_pin_card（榜单卡同款展示体）
        TextView tvTitle = card.findViewById(R.id.tvTitle);
        tvTitle.setText(name);
        TextView tvBadge = card.findViewById(R.id.tvBadge);
        tvBadge.setVisibility(View.GONE);
        TextView tvSubtitle = card.findViewById(R.id.tvSubtitle);
        tvSubtitle.setVisibility(View.GONE);

        ImageView avatar = card.findViewById(R.id.ivPoster);
        // v3.1.40 M4：头像与影视海报统一 fitCenter（按比例不裁切，配合 vs_240 卡高）
        avatar.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // 与榜单卡同口径：w=214 / h=280
        int radius = AutoSizeUtils.mm2px(card.getContext(), 10);
        int w = AutoSizeUtils.mm2px(card.getContext(), 214);
        int h = AutoSizeUtils.mm2px(card.getContext(), 280);
        if (!TextUtils.isEmpty(item.profilePath)) {
            ImgUtil.load(PinConfig.IMG_POSTER + item.profilePath, avatar, radius, w, h, name,
                    ImageView.ScaleType.FIT_CENTER);
        } else {
            ImgUtil.load("", avatar, radius, w, h, name, ImageView.ScaleType.FIT_CENTER);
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
        // v3.1.40：海报卡统一为 item_pin_card：片名走底部渐变条，左上角标只保留类型（±集数），不显示评分/年份
        TextView tvTitle = card.findViewById(R.id.tvTitle);
        tvTitle.setText(title);

        TextView tvBadge = card.findViewById(R.id.tvBadge);
        // v3.1.19：季详情富化后带出集数（如「剧集 · 12集」）
        String badge = item.episodeCount > 0
                ? (item.typeLabel() + " · " + item.episodeCount + "集") : item.typeLabel();
        if (!TextUtils.isEmpty(badge)) {
            tvBadge.setText(badge);
            tvBadge.setVisibility(View.VISIBLE);
        } else {
            tvBadge.setText("");
            tvBadge.setVisibility(View.GONE);
        }

        TextView tvSubtitle = card.findViewById(R.id.tvSubtitle);
        tvSubtitle.setVisibility(View.GONE);

        ImageView poster = card.findViewById(R.id.ivPoster);
        // 与榜单卡同口径：radius=10，w=214 / h=280
        int radius = AutoSizeUtils.mm2px(card.getContext(), 10);
        int w = AutoSizeUtils.mm2px(card.getContext(), 214);
        int h = AutoSizeUtils.mm2px(card.getContext(), 280);
        // v3.1.30：统一 w500 海报 → backdrop → 文字占位，保证与简介页/人物页一致
        PosterResolver.loadCard(item.posterPath, item.backdropPath, "", poster, radius, w, h, title);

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

    /**
     * v3.1.19：源站搜索卡片（海报占位 + 源站标题 + 源名小字）。
     * 焦点 / 点击行为与影视卡一致（card focusable/clickable + key listener）。
     */
    private void bindSourceCard(final View card, final Movie.Video item, final String sourceKey,
                                final int column, final int rowCount) {
        String title = item.name == null ? "" : item.name;
        TextView tvTitle = card.findViewById(R.id.tvSourceTitle);
        tvTitle.setText(title);
        TextView tvSource = card.findViewById(R.id.tvSourceName);
        // v3.1.30：副行补主演（人名场景便于辨识按 actor 命中的合法片源），源名仍保留在前；
        // 源站 actor 常很长，截取前 3 人避免单行截断后看不到主演信息
        String src = sourceName(sourceKey);
        String actor = shortActor(item.actor);
        if (!TextUtils.isEmpty(actor)) {
            String actorText = "主演: " + actor;
            tvSource.setText(TextUtils.isEmpty(src) ? actorText : (src + " · " + actorText));
        } else {
            tvSource.setText(src);
        }

        ImageView poster = card.findViewById(R.id.ivSourcePoster);
        int w = AutoSizeUtils.mm2px(card.getContext(), 160);
        int h = AutoSizeUtils.mm2px(card.getContext(), 240);
        // v3.1.30：源站 pic 经 PosterResolver 归一，宽高比 >1.3 的横图/空代理参数由 ImgUtil 落文字占位
        PosterResolver.loadCard("", "", item.pic, poster, 6, w, h, title);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                if (listener != null) listener.onSourceClick(item, sourceKey);
            }
        });
        card.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                return listener != null && listener.onCardKey(card, keyCode, event, column, false, rowCount);
            }
        });
    }

    /** 源站主演串截取前 3 人（顿号连接，仍有更多时追加「等」），避免单行省略后完全不可见。 */
    private static String shortActor(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String src = raw.trim().replace('\n', ' ');
        String[] parts = src.split("[,，/、]");
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (String p : parts) {
            String n = p == null ? "" : p.trim();
            if (n.isEmpty()) continue;
            if (sb.length() > 0) sb.append("、");
            sb.append(n);
            count++;
            if (count >= 3) {
                if (sb.length() < src.length()) sb.append("等");
                break;
            }
        }
        return sb.toString();
    }

    /** 源名（用于卡片小字）：取当前源配置名，缺失时回退 sourceKey。 */
    private static String sourceName(String sourceKey) {
        if (TextUtils.isEmpty(sourceKey)) return "";
        try {
            com.github.tvbox.osc.bean.SourceBean bean =
                    com.github.tvbox.osc.api.ApiConfig.get().getSource(sourceKey);
            if (bean != null && !TextUtils.isEmpty(bean.getName())) return bean.getName();
        } catch (Throwable ignored) {
        }
        return sourceKey;
    }
}
