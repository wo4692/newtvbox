package com.github.tvbox.osc.ui.activity;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.ui.adapter.SelectDialogAdapter;
import com.github.tvbox.osc.ui.dialog.SelectDialog;
import com.github.tvbox.osc.util.SourceManager;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 频道管理（左栏数据源）：显示/移出到「不常用频道」/恢复/自定义排序/精选/网盘绑定标记。
 * 全程遥控器方向键+确定键可操作。
 */
public class SourceManageActivity extends BaseActivity {

    /** 操作项下标：0 设为首页 / 1 上移 / 2 下移 / 3 移出 / 4 精选 / 5 绑定（可选）。 */
    private static final int OP_MOVE_UP = 1;
    private static final int OP_MOVE_DOWN = 2;

    private TvRecyclerView mListView;
    private ManageAdapter mAdapter;
    private TextView tabVisible;
    private TextView tabHidden;
    private TextView tvSummary;
    private boolean showHidden = false;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_source_manage;
    }

    @Override
    protected void init() {
        mListView = findViewById(R.id.sourceList);
        tabVisible = findViewById(R.id.tabVisible);
        tabHidden = findViewById(R.id.tabHidden);
        tvSummary = findViewById(R.id.tvSummary);
        mListView.setLayoutManager(new V7LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
        mAdapter = new ManageAdapter();
        mListView.setAdapter(mAdapter);
        mAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                if (position < 0 || position >= mAdapter.getData().size()) return;
                handleItem(mAdapter.getData().get(position));
            }
        });
        tabVisible.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchMode(false);
            }
        });
        tabHidden.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchMode(true);
            }
        });
        switchMode(false);
        mListView.post(new Runnable() {
            @Override
            public void run() {
                if (mAdapter.getItemCount() > 0) {
                    mListView.requestFocus();
                    mListView.setSelectedPosition(0);
                } else {
                    tabVisible.requestFocus();
                }
            }
        });
    }

    private void switchMode(boolean hidden) {
        showHidden = hidden;
        refresh();
        if (hidden) {
            tabHidden.requestFocus();
        } else {
            tabVisible.requestFocus();
        }
    }

    private void refresh() {
        List<SourceBean> display = showHidden ? SourceManager.getHiddenSources() : SourceManager.getVisibleSources();
        mAdapter.setHiddenMode(showHidden);
        mAdapter.setNewData(new ArrayList<>(display));
        int visibleCount = SourceManager.getVisibleSources().size();
        int hiddenCount = SourceManager.getHiddenSources().size();
        tabVisible.setText((showHidden ? "  " : "▶ ") + "显示频道 (" + visibleCount + ")");
        tabHidden.setText((showHidden ? "▶ " : "  ") + "不常用频道 (" + hiddenCount + ")");
        // v3.1.1：补上 0xFF alpha（原 0x02F8E1 / 0xFFFFFF 缺 alpha 会被当全透明）
        tabVisible.setTextColor(showHidden ? 0xFFCCCCCC : 0xFF02F8E1);
        tabHidden.setTextColor(showHidden ? 0xFF02F8E1 : 0xFFCCCCCC);
        tvSummary.setText("当前首页：" + ApiConfig.get().getHomeSourceBean().getName());
    }

    private void handleItem(final SourceBean bean) {
        if (bean == null) return;
        if (showHidden) {
            SourceManager.restore(bean.getKey());
            Toast.makeText(this, "已恢复显示：" + bean.getName(), Toast.LENGTH_SHORT).show();
            refresh();
            return;
        }
        final List<String> ops = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        ops.add("设为当前首页源");
        actions.add(new Runnable() {
            @Override
            public void run() {
                ApiConfig.get().setSourceBean(bean);
                Toast.makeText(SourceManageActivity.this, "已设为首页源：" + bean.getName(), Toast.LENGTH_SHORT).show();
            }
        });
        ops.add("上移");
        actions.add(new Runnable() {
            @Override
            public void run() {
                boolean moved = SourceManager.moveBy(bean.getKey(), -1);
                Toast.makeText(SourceManageActivity.this, moved ? "已上移" : "已到顶部", Toast.LENGTH_SHORT).show();
            }
        });
        ops.add("下移");
        actions.add(new Runnable() {
            @Override
            public void run() {
                boolean moved = SourceManager.moveBy(bean.getKey(), 1);
                Toast.makeText(SourceManageActivity.this, moved ? "已下移" : "已到底部", Toast.LENGTH_SHORT).show();
            }
        });
        ops.add("移出到「不常用频道」");
        actions.add(new Runnable() {
            @Override
            public void run() {
                if (SourceManager.getVisibleSources().size() <= 1) {
                    Toast.makeText(SourceManageActivity.this, "至少保留一个显示频道", Toast.LENGTH_SHORT).show();
                    return;
                }
                boolean isHome = bean.getKey() != null && bean.getKey().equals(ApiConfig.get().getHomeSourceBean().getKey());
                SourceManager.hide(bean.getKey());
                Toast.makeText(SourceManageActivity.this, "已移入不常用频道：" + bean.getName(), Toast.LENGTH_SHORT).show();
                if (isHome) {
                    Toast.makeText(SourceManageActivity.this, "首页已自动切换为：" + ApiConfig.get().getHomeSourceBean().getName(), Toast.LENGTH_SHORT).show();
                }
            }
        });
        final boolean manual = SourceManager.isManualFeatured(bean.getKey());
        ops.add(manual ? "取消手动精选" : "设为手动精选");
        actions.add(new Runnable() {
            @Override
            public void run() {
                boolean next = SourceManager.toggleManualFeatured(bean.getKey());
                Toast.makeText(SourceManageActivity.this, next ? "已设为手动精选" : "已取消手动精选", Toast.LENGTH_SHORT).show();
            }
        });
        if (SourceManager.isAccountRequired(bean)) {
            final boolean bound = SourceManager.isBound(bean.getKey());
            ops.add(bound ? "取消已绑定标记" : "标记为已绑定账号");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    SourceManager.setBound(bean.getKey(), !bound);
                    Toast.makeText(SourceManageActivity.this, !bound ? "已标记为已绑定账号" : "已取消绑定标记", Toast.LENGTH_SHORT).show();
                }
            });
        }
        SelectDialog<String> dialog = new SelectDialog<>(this);
        dialog.setTip(bean.getName());
        dialog.setAdapter(new SelectDialogAdapter.SelectDialogInterface<String>() {
            @Override
            public void click(String value, int pos) {
                if (pos < 0 || pos >= actions.size()) return;
                // v3.1.1：上移/下移弹窗不关闭、焦点留在该项、列表实时刷新，可连续按
                boolean keepOpen = (pos == OP_MOVE_UP || pos == OP_MOVE_DOWN);
                if (!keepOpen) dialog.dismiss();
                actions.get(pos).run();
                refresh();
            }

            @Override
            public String getDisplay(String val) {
                return val;
            }
        }, new DiffUtil.ItemCallback<String>() {
            @Override
            public boolean areItemsTheSame(@NonNull String oldItem, @NonNull String newItem) {
                return oldItem.equals(newItem);
            }

            @Override
            public boolean areContentsTheSame(@NonNull String oldItem, @NonNull String newItem) {
                return oldItem.equals(newItem);
            }
        }, ops, 0);
        dialog.show();
    }

    private class ManageAdapter extends BaseQuickAdapter<SourceBean, BaseViewHolder> {
        private boolean hiddenMode;

        ManageAdapter() {
            super(R.layout.item_source_manage, new ArrayList<SourceBean>());
        }

        void setHiddenMode(boolean hiddenMode) {
            this.hiddenMode = hiddenMode;
        }

        @Override
        protected void convert(@NonNull BaseViewHolder helper, SourceBean item) {
            TextView tv = helper.getView(R.id.tvSourceItem);
            int pos = helper.getAdapterPosition();
            SpannableStringBuilder sb = new SpannableStringBuilder();
            if (hiddenMode) {
                sb.append(item.getName());
                int start = sb.length();
                sb.append("  ▸ 点「确定」恢复显示");
                sb.setSpan(new ForegroundColorSpan(0xFF02F8E1), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                sb.append((pos + 1) + ". ");
                boolean featured = SourceManager.isFeatured(item.getKey());
                boolean account = SourceManager.isAccountRequired(item);
                if (featured) {
                    int start = sb.length();
                    sb.append("★精选 ");
                    sb.setSpan(new ForegroundColorSpan(Color.parseColor("#FFD54F")), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                if (account) {
                    int start = sb.length();
                    boolean bound = SourceManager.isBound(item.getKey());
                    sb.append(bound ? "✔已绑定 " : "⚠需绑定账号 ");
                    sb.setSpan(new ForegroundColorSpan(Color.parseColor(bound ? "#7AE582" : "#FF8A65")), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                sb.append(item.getName());
                if (item.getKey().equals(ApiConfig.get().getHomeSourceBean().getKey())) {
                    int start = sb.length();
                    sb.append("  【当前首页】");
                    sb.setSpan(new ForegroundColorSpan(0xFF02F8E1), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            tv.setText(sb);
        }
    }
}
