package com.github.tvbox.osc.ui.home;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;

import java.util.ArrayList;
import java.util.List;

/** 自有首页 8 项横向主导航（主页 / 热播电影 / 热播剧集 / 热播综艺 / 电影筛选 / 电视筛选 / 电影榜单 / 电视剧榜单）。 */
public final class OwnHomeNavAdapter extends BaseQuickAdapter<OwnHomeNavAdapter.NavItem, BaseViewHolder> {

    public static final class NavItem {
        public final String key;
        public final String label;
        public final OwnHomeMode mode;
        public final String group;
        public final boolean showFilterIcon;

        public NavItem(String key, String label, OwnHomeMode mode, String group, boolean showFilterIcon) {
            this.key = key;
            this.label = label;
            this.mode = mode;
            this.group = group;
            this.showFilterIcon = showFilterIcon;
        }
    }

    public static List<NavItem> defaultItems() {
        List<NavItem> list = new ArrayList<>();
        list.add(new NavItem("home", "主页", OwnHomeMode.HOME, "", false));
        list.add(new NavItem("movie_hot", "热播电影", OwnHomeMode.HOT, "movie_hot", false));
        list.add(new NavItem("series_hot", "热播剧集", OwnHomeMode.HOT, "series_hot", false));
        list.add(new NavItem("variety_hot", "热播综艺", OwnHomeMode.HOT, "variety_hot", false));
        list.add(new NavItem("filter_movie", "电影筛选", OwnHomeMode.FILTER, "movie", true));
        list.add(new NavItem("filter_tv", "电视筛选", OwnHomeMode.FILTER, "tv", true));
        list.add(new NavItem("chart_movie", "电影榜单", OwnHomeMode.CHART, "movie_rank", false));
        list.add(new NavItem("chart_tv", "电视剧榜单", OwnHomeMode.CHART, "series_rank", false));
        return list;
    }

    public OwnHomeNavAdapter() {
        super(R.layout.item_home_sort, new ArrayList<NavItem>());
    }

    @Override
    protected void convert(BaseViewHolder helper, NavItem item) {
        helper.setText(R.id.tvTitle, item.label);
        helper.setVisible(R.id.tvFilter, item.showFilterIcon);
        helper.setVisible(R.id.tvFilterColor, false);
    }
}
