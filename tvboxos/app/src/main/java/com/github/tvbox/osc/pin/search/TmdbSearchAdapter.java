package com.github.tvbox.osc.pin.search;

import android.text.TextUtils;
import android.widget.ImageView;
import android.view.View;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseMultiItemQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.chad.library.adapter.base.entity.MultiItemEntity;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.person.TmdbPerson;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.6 TMDB 直搜结果统一列表适配器：搜索摘要 / 分区标题 / 影人卡片 / 影视卡片共用一个
 * 7 列网格（GridLayoutManager），分区标题占满整行。影人头像与影视海报使用相同尺寸
 * （列宽满铺 × vs_240 高，2:3 竖版），头像与影视卡片同宽同高、焦点统一由网格管理。
 *
 * <p>行类型见 {@link Row}；分区标题不可聚焦，整页滚动由列表整体负责（不再拆两个 RecyclerView）。</p>
 */
public class TmdbSearchAdapter extends BaseMultiItemQuickAdapter<TmdbSearchAdapter.Row, BaseViewHolder> {

    public static final int TYPE_HEADER = 0;
    public static final int TYPE_SECTION = 1;
    public static final int TYPE_PERSON = 2;
    public static final int TYPE_VIDEO = 3;

    /** 结果列表的一行：只有一种数据非空。 */
    public static final class Row implements MultiItemEntity {
        public final int type;
        public final String text;
        public final TmdbPerson.Item person;
        public final TmdbVideoItem video;

        private Row(int type, String text, TmdbPerson.Item person, TmdbVideoItem video) {
            this.type = type;
            this.text = text == null ? "" : text;
            this.person = person;
            this.video = video;
        }

        public static Row header(String text) {
            return new Row(TYPE_HEADER, text, null, null);
        }

        public static Row section(String text) {
            return new Row(TYPE_SECTION, text, null, null);
        }

        public static Row person(TmdbPerson.Item item) {
            return new Row(TYPE_PERSON, null, item, null);
        }

        public static Row video(TmdbVideoItem item) {
            return new Row(TYPE_VIDEO, null, null, item);
        }

        @Override
        public int getItemType() {
            return type;
        }
    }

    public TmdbSearchAdapter() {
        super(new ArrayList<Row>());
        addItemType(TYPE_HEADER, R.layout.item_tmdb_search_header);
        addItemType(TYPE_SECTION, R.layout.item_tmdb_section_header);
        addItemType(TYPE_PERSON, R.layout.item_tmdb_person_card);
        addItemType(TYPE_VIDEO, R.layout.item_tmdb_search_video);
    }

    /** 一次性构建结果行：搜索摘要 + 影人区（有则加）+ 影视区（有则加）。 */
    public static List<Row> buildRows(String header, List<TmdbPerson.Item> persons, List<TmdbVideoItem> videos) {
        List<Row> rows = new ArrayList<Row>();
        if (!TextUtils.isEmpty(header)) rows.add(Row.header(header));
        if (persons != null && !persons.isEmpty()) {
            rows.add(Row.section("影人"));
            for (TmdbPerson.Item p : persons) {
                if (p != null) rows.add(Row.person(p));
            }
        }
        if (videos != null && !videos.isEmpty()) {
            rows.add(Row.section("影视"));
            for (TmdbVideoItem v : videos) {
                if (v != null) rows.add(Row.video(v));
            }
        }
        return rows;
    }

    /** 列表中第一个可聚焦行（影人或影视卡片）的下标；无则 -1。 */
    public int firstFocusablePosition() {
        List<Row> data = getData();
        for (int i = 0; i < data.size(); i++) {
            int t = data.get(i).type;
            if (t == TYPE_PERSON || t == TYPE_VIDEO) return i;
        }
        return -1;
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
            case TYPE_PERSON:
                convertPerson(helper, row.person);
                break;
            case TYPE_VIDEO:
                convertVideo(helper, row.video);
                break;
            default:
                break;
        }
    }

    private void convertPerson(BaseViewHolder helper, TmdbPerson.Item item) {
        if (item == null) return;
        final String name = item.pickName();
        helper.setText(R.id.tvPersonName, name);

        // 副文案：英文名 / 原文名（单行省略，避免卡片高度失控）
        List<String> lines = item.nameLines();
        StringBuilder sub = new StringBuilder();
        for (int i = 1; i < lines.size(); i++) {
            String s = lines.get(i);
            if (TextUtils.isEmpty(s)) continue;
            if (sub.length() > 0) sub.append(" / ");
            sub.append(s);
        }
        TextView tvSub = helper.getView(R.id.tvPersonSub);
        if (sub.length() > 0) {
            tvSub.setText(sub.toString());
            tvSub.setVisibility(View.VISIBLE);
        } else {
            tvSub.setText("");
            tvSub.setVisibility(View.GONE);
        }

        helper.setText(R.id.tvPersonDept, item.departmentLabel());

        TextView tvKnown = helper.getView(R.id.tvPersonKnown);
        String known = item.knownForLabel();
        if (TextUtils.isEmpty(known)) {
            tvKnown.setText("");
            tvKnown.setVisibility(View.GONE);
        } else {
            tvKnown.setText(known);
            tvKnown.setVisibility(View.VISIBLE);
        }

        ImageView avatar = helper.getView(R.id.ivPersonAvatar);
        // v3.1.6：头像图与影视海报同尺寸（列宽满铺 × vs_240、2:3 FIT_CENTER 不裁切）
        int w = AutoSizeUtils.mm2px(avatar.getContext(), 160);
        int h = AutoSizeUtils.mm2px(avatar.getContext(), 240);
        if (!TextUtils.isEmpty(item.profilePath)) {
            ImgUtil.load(PinConfig.IMG_POSTER + item.profilePath, avatar, 6, w, h, name,
                    ImageView.ScaleType.FIT_CENTER);
        } else {
            avatar.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ImgUtil.load("", avatar, 6, w, h, name, ImageView.ScaleType.FIT_CENTER);
        }
    }

    private void convertVideo(BaseViewHolder helper, TmdbVideoItem item) {
        if (item == null) return;
        String title = TextUtils.isEmpty(item.title) ? item.originalTitle : item.title;
        helper.setText(R.id.tvVideoTitle, title);
        helper.setText(R.id.tvVideoType, item.typeLabel());

        TextView tvYear = helper.getView(R.id.tvVideoYear);
        if (item.year > 0) {
            tvYear.setText(String.valueOf(item.year));
            tvYear.setVisibility(View.VISIBLE);
        } else {
            tvYear.setText("");
            tvYear.setVisibility(View.GONE);
        }

        TextView tvRating = helper.getView(R.id.tvVideoRating);
        if (item.voteAvg > 0) {
            tvRating.setText(String.format(Locale.ROOT, "%.1f", item.voteAvg));
            tvRating.setVisibility(View.VISIBLE);
        } else {
            tvRating.setText("");
            tvRating.setVisibility(View.GONE);
        }

        ImageView poster = helper.getView(R.id.ivPoster);
        // 7 列网格列宽约 171mm、卡片内宽约 159mm；按 160×240（2:3）显式 FIT_CENTER，海报完整不裁切
        int w = AutoSizeUtils.mm2px(poster.getContext(), 160);
        int h = AutoSizeUtils.mm2px(poster.getContext(), 240);
        if (!TextUtils.isEmpty(item.posterPath)) {
            ImgUtil.load(PinConfig.IMG_POSTER + item.posterPath, poster, 6, w, h, title,
                    ImageView.ScaleType.FIT_CENTER);
        } else {
            poster.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ImgUtil.load("", poster, 6, w, h, title, ImageView.ScaleType.FIT_CENTER);
        }
    }
}
