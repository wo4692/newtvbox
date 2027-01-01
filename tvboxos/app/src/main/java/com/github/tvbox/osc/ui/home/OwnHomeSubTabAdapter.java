package com.github.tvbox.osc.ui.home;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;

import java.util.ArrayList;

/** 榜单浏览子 tab（*_rank 首屏 + /v1/charts 具名榜惰性加载）。 */
public final class OwnHomeSubTabAdapter extends BaseQuickAdapter<OwnHomeSubTabAdapter.Tab, BaseViewHolder> {

    public static final class Tab {
        public final String key;
        public final String label;
        /** true = /v1/hot?group=；false = /v1/charts?key=。 */
        public final boolean hotGroup;

        public Tab(String key, String label, boolean hotGroup) {
            this.key = key;
            this.label = label;
            this.hotGroup = hotGroup;
        }
    }

    public OwnHomeSubTabAdapter() {
        super(R.layout.item_own_home_tab, new ArrayList<Tab>());
    }

    @Override
    protected void convert(BaseViewHolder helper, Tab item) {
        if (item == null) return;
        helper.setText(R.id.tvTab, item.label);
    }
}
