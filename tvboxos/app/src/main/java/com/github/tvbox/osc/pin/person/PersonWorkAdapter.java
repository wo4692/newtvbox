package com.github.tvbox.osc.pin.person;

import android.text.TextUtils;
import android.widget.ImageView;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseMultiItemQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.chad.library.adapter.base.entity.MultiItemEntity;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.6 人物页右栏代表作横向列表适配器：电影 / 电视剧各一行，展示代表作品卡片，
 * 末尾固定一张「全部」卡片（点击进入全屏海报网格页）。
 */
public class PersonWorkAdapter extends BaseMultiItemQuickAdapter<PersonWorkAdapter.Row, BaseViewHolder> {

    public static final int TYPE_WORK = 1;
    public static final int TYPE_ALL = 2;

    /** 一行数据：作品卡片或「全部」入口。 */
    public static final class Row implements MultiItemEntity {
        public final int type;
        public final TmdbCredit credit;
        public final int total;

        private Row(int type, TmdbCredit credit, int total) {
            this.type = type;
            this.credit = credit;
            this.total = total;
        }

        public static Row work(TmdbCredit c) {
            return new Row(TYPE_WORK, c, 0);
        }

        public static Row all(int total) {
            return new Row(TYPE_ALL, null, total);
        }

        @Override
        public int getItemType() {
            return type;
        }
    }

    public PersonWorkAdapter() {
        super(new ArrayList<Row>());
        addItemType(TYPE_WORK, R.layout.item_person_work_card);
        addItemType(TYPE_ALL, R.layout.item_person_all_card);
    }

    @Override
    protected void convert(BaseViewHolder helper, Row row) {
        if (row == null) return;
        if (row.type == TYPE_ALL) {
            TextView tvCount = helper.getView(R.id.tvAllCount);
            tvCount.setText("共 " + Math.max(0, row.total) + " 部");
            return;
        }
        if (row.type != TYPE_WORK || row.credit == null) return;
        TmdbCredit c = row.credit;
        String title = TextUtils.isEmpty(c.title) ? c.titleOrig : c.title;
        helper.setText(R.id.tvWorkTitle, title);
        StringBuilder sub = new StringBuilder();
        if (c.year > 0) sub.append(c.year);
        String role = c.roleLabel();
        if (!TextUtils.isEmpty(role)) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(role);
        }
        helper.setText(R.id.tvWorkSub, sub.toString());

        ImageView poster = helper.getView(R.id.ivWorkPoster);
        // 卡片宽 vs_160、内边距 vs_6 → 海报 148×220（2:3）
        int w = AutoSizeUtils.mm2px(poster.getContext(), 148);
        int h = AutoSizeUtils.mm2px(poster.getContext(), 220);
        String url = TextUtils.isEmpty(c.posterPath) ? "" : (PinConfig.IMG_POSTER + c.posterPath);
        ImgUtil.load(url, poster, 6, w, h, title);
    }
}
