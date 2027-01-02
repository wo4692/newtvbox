package com.github.tvbox.osc.pin.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.tmdb.TmdbSeasonBrief;
import com.github.tvbox.osc.pin.ui.adapter.SeasonCreditGridAdapter;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 「查看全部季」7 列海报网格（参照演员全部电影的展示方式，按时间顺序展示各季海报）。
 * 点选任一季直接 {@code setResult(RESULT_OK, EXTRA_SELECTED_SEASON)} 返回简介页，
 * 由简介页软导向右栏片源，不重开详情。
 */
public class SeasonCreditsActivity extends BaseActivity {

    public static final String EXTRA_SEASONS = "season_briefs";
    public static final String EXTRA_SELECTED_SEASON = "selected_season";
    public static final String EXTRA_TITLE = "title";

    private static final int SPAN_COUNT = 7;
    private static final int SORT_OLD = 0;
    private static final int SORT_NEW = 1;

    private TextView tvTitle;
    private TextView tvEmpty;
    private TextView btnEmptyBack;
    private LinearLayout llSort;
    private TextView btnSortOld;
    private TextView btnSortNew;
    private TvRecyclerView rvGrid;
    private SeasonCreditGridAdapter adapter;

    private List<TmdbSeasonBrief> allSeasons = new ArrayList<>();
    private int sortMode = SORT_OLD;
    private boolean destroyed;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_season_credits;
    }

    @Override
    protected void init() {
        Intent intent = getIntent();
        Bundle b = intent == null ? null : intent.getExtras();
        String title = b == null ? "" : PinText.safe(b.getString(EXTRA_TITLE, ""));
        ArrayList<TmdbSeasonBrief> raw = null;
        if (b != null) {
            try {
                raw = (ArrayList<TmdbSeasonBrief>) b.getSerializable(EXTRA_SEASONS);
            } catch (Throwable ignored) {
            }
        }
        allSeasons = filterAired(raw);
        bindViews();
        tvTitle.setText((TextUtils.isEmpty(title) ? "" : title + " · ") + "查看全部季");
        renderSeasons();
    }

    /** H4：过滤 season_number=0 特别篇与未来季（air_date 空按季号兜底，勿误判未来季）。 */
    private static List<TmdbSeasonBrief> filterAired(List<TmdbSeasonBrief> src) {
        List<TmdbSeasonBrief> out = new ArrayList<>();
        if (src == null) return out;
        for (TmdbSeasonBrief s : src) {
            if (TmdbSeasonBrief.aired(s)) out.add(s.copy());
        }
        return out;
    }

    private void bindViews() {
        tvTitle = findViewById(R.id.tvSeasonsTitle);
        tvEmpty = findViewById(R.id.tvSeasonsEmpty);
        btnEmptyBack = findViewById(R.id.btnSeasonsEmptyBack);
        llSort = findViewById(R.id.llSeasonSort);
        btnSortOld = findViewById(R.id.btnSortOld);
        btnSortNew = findViewById(R.id.btnSortNew);
        rvGrid = findViewById(R.id.rvSeasonsGrid);

        btnEmptyBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                finish();
            }
        });
        bindSortButton(btnSortOld, SORT_OLD, null, btnSortNew);
        bindSortButton(btnSortNew, SORT_NEW, btnSortOld, null);

        rvGrid.setHasFixedSize(true);
        rvGrid.setLayoutManager(new V7GridLayoutManager(mContext, SPAN_COUNT));
        adapter = new SeasonCreditGridAdapter();
        rvGrid.setAdapter(adapter);
        // 网格按上键进入顶部排序栏，便于切换时间顺序
        rvGrid.setOnInBorderKeyEventListener(new TvRecyclerView.OnInBorderKeyEventListener() {
            @Override
            public boolean onInBorderKeyEvent(int direction, View focused) {
                if (direction == View.FOCUS_UP && llSort != null && llSort.getVisibility() == View.VISIBLE) {
                    currentSortButton().requestFocus();
                    return true;
                }
                return false;
            }
        });
        adapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter a, View view, int position) {
                FastClickCheckUtil.check(view);
                if (destroyed || position < 0 || position >= adapter.getData().size()) return;
                TmdbSeasonBrief s = adapter.getData().get(position);
                if (s == null || s.season <= 0) return;
                Intent data = new Intent();
                data.putExtra(EXTRA_SELECTED_SEASON, s.season);
                setResult(RESULT_OK, data);
                finish();
            }
        });
    }

    private void bindSortButton(final TextView btn, final int mode,
                                final TextView right, final TextView left) {
        if (btn == null) return;
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                applySort(mode);
            }
        });
        btn.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (left != null) left.requestFocus();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (right != null) right.requestFocus();
                    else focusFirstGridItem();
                    return true;
                }
                return false;
            }
        });
    }

    private TextView currentSortButton() {
        return sortMode == SORT_NEW ? btnSortNew : btnSortOld;
    }

    private void updateSortUi() {
        btnSortOld.setTextColor(getResources().getColor(sortMode == SORT_OLD
                ? R.color.color_02F8E1 : R.color.color_BBFFFFFF));
        btnSortNew.setTextColor(getResources().getColor(sortMode == SORT_NEW
                ? R.color.color_02F8E1 : R.color.color_BBFFFFFF));
    }

    private void applySort(int mode) {
        if (sortMode == mode) return;
        sortMode = mode;
        updateSortUi();
        renderSeasons();
    }

    private void renderSeasons() {
        List<TmdbSeasonBrief> sorted = sortSeasons(allSeasons, sortMode);
        adapter.setNewData(sorted);
        updateSortUi();
        if (sorted.isEmpty()) {
            llSort.setVisibility(View.GONE);
            tvEmpty.setVisibility(View.VISIBLE);
            btnEmptyBack.setVisibility(View.VISIBLE);
            btnEmptyBack.requestFocus();
            return;
        }
        llSort.setVisibility(View.VISIBLE);
        tvEmpty.setVisibility(View.GONE);
        btnEmptyBack.setVisibility(View.GONE);
        rvGrid.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing() || adapter.getData().isEmpty()) return;
                rvGrid.setSelection(0);
                focusFirstGridItem();
            }
        });
    }

    private void focusFirstGridItem() {
        if (destroyed || isFinishing() || rvGrid == null || adapter == null
                || adapter.getData().isEmpty()) return;
        rvGrid.setSelection(0);
        RecyclerView.ViewHolder vh = rvGrid.findViewHolderForAdapterPosition(0);
        View first = vh == null ? null : vh.itemView;
        if (first != null && first.requestFocus()) return;
        rvGrid.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing() || adapter.getData().isEmpty()) return;
                rvGrid.setSelection(0);
                RecyclerView.ViewHolder vh2 = rvGrid.findViewHolderForAdapterPosition(0);
                View f2 = vh2 == null ? null : vh2.itemView;
                if (f2 != null) f2.requestFocus();
            }
        });
    }

    /** 默认 air_date 升序（第1季→最新季）；空/重复日期以 season_number 升序兜底。 */
    private static List<TmdbSeasonBrief> sortSeasons(List<TmdbSeasonBrief> src, final int mode) {
        List<TmdbSeasonBrief> out = new ArrayList<>();
        if (src != null) {
            for (TmdbSeasonBrief s : src) {
                if (s != null) out.add(s.copy());
            }
        }
        Collections.sort(out, new Comparator<TmdbSeasonBrief>() {
            @Override
            public int compare(TmdbSeasonBrief a, TmdbSeasonBrief b) {
                String da = TextUtils.isEmpty(a.airDate) ? "" : a.airDate;
                String db = TextUtils.isEmpty(b.airDate) ? "" : b.airDate;
                if (da.isEmpty() || db.isEmpty() || da.equals(db)) {
                    return a.season - b.season;
                }
                int cmp = da.compareTo(db);
                if (cmp == 0) return a.season - b.season;
                return mode == SORT_NEW ? -cmp : cmp;
            }
        });
        return out;
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 返回键回到本页或焦点丢失时恢复网格焦点
        if (adapter != null && !adapter.getData().isEmpty()) {
            View root = getWindow() == null ? null : getWindow().getDecorView();
            View focus = root == null ? null : root.findFocus();
            if (focus == null || !focus.isFocusable()) focusFirstGridItem();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }
}
