package com.github.tvbox.osc.pin.person;

import android.text.TextUtils;
import android.view.ViewGroup;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;
import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.2 人物页右栏作品分组列表适配器：分区标题不可聚焦，作品行线性 TV 焦点。
 */
public class TmdbCreditAdapter extends BaseQuickAdapter<Object, BaseViewHolder> {

    static final int TYPE_HEADER = 0;
    static final int TYPE_CREDIT = 1;

    public TmdbCreditAdapter() {
        super(R.layout.item_person_credit, new ArrayList<Object>());
    }

    @Override
    protected int getDefItemViewType(int position) {
        Object item = position >= 0 && position < getData().size() ? getData().get(position) : null;
        return item instanceof String ? TYPE_HEADER : TYPE_CREDIT;
    }

    @Override
    protected BaseViewHolder onCreateDefViewHolder(ViewGroup parent, int viewType) {
        return createBaseViewHolder(parent,
                viewType == TYPE_HEADER ? R.layout.item_person_credit_header : R.layout.item_person_credit);
    }

    @Override
    protected void convert(BaseViewHolder helper, Object item) {
        if (item instanceof String) {
            helper.setText(R.id.tvCreditHeader, (String) item);
            return;
        }
        if (!(item instanceof TmdbCredit)) return;
        TmdbCredit c = (TmdbCredit) item;
        String title = TextUtils.isEmpty(c.title) ? c.titleOrig : c.title;
        helper.setText(R.id.tvCreditTitle, title);
        helper.setText(R.id.tvCreditRole, c.roleLabel());
        helper.setText(R.id.tvCreditYear, c.year > 0 ? String.valueOf(c.year) : "");
        ImageView poster = helper.getView(R.id.ivCreditPoster);
        String url = TextUtils.isEmpty(c.posterPath) ? "" : (PinConfig.IMG_POSTER + c.posterPath);
        ImgUtil.load(url, poster, 6,
                AutoSizeUtils.mm2px(poster.getContext(), 60),
                AutoSizeUtils.mm2px(poster.getContext(), 90), title);
    }

    /** 把「参演电影（N）」+ 电影列表 + 「参演电视剧（N）」+ 剧集列表拼为扁平列表。 */
    public static List<Object> buildRows(List<TmdbCredit> movies, List<TmdbCredit> tvs) {
        ArrayList<Object> rows = new ArrayList<Object>();
        int m = movies == null ? 0 : movies.size();
        int t = tvs == null ? 0 : tvs.size();
        rows.add("参演电影（" + m + "）");
        if (movies != null) rows.addAll(movies);
        rows.add("参演电视剧（" + t + "）");
        if (tvs != null) rows.addAll(tvs);
        return rows;
    }
}
