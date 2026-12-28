package com.github.tvbox.osc.pin.person;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * v3.1.11 人物全部作品页：电影 / 电视剧参演作品全量展示为海报铺满屏幕的 7 列网格，
 * 顶部支持「热度 / 最新 / 高分」排序（遥控器左右切换，重排后焦点回第一张并置顶）。
 * 由人物简介页右栏「全部」卡片进入；点击海报进影片简介页。
 */
public class PersonCreditsActivity extends BaseActivity {

    public static final String EXTRA_PERSON_ID = "person_id";
    public static final String EXTRA_PERSON_NAME = "person_name";
    public static final String EXTRA_MEDIA_TYPE = "media_type";

    private static final int SPAN_COUNT = 7;
    private static final int SORT_HOT = 0;
    private static final int SORT_NEW = 1;
    private static final int SORT_RATING = 2;

    private TextView tvTitle;
    private TextView tvEmpty;
    private TextView tvError;
    private TextView btnBack;
    private TextView btnEmptyBack;
    private LinearLayout llSort;
    private TextView btnSortHot;
    private TextView btnSortNew;
    private TextView btnSortRating;
    private View llError;
    private ProgressBar pbLoading;
    private TvRecyclerView rvGrid;
    private PersonCreditGridAdapter adapter;

    private long personId;
    private String personName = "";
    private String mediaType = "movie";
    private int sortMode = SORT_HOT;
    private List<TmdbCredit> allCredits = new ArrayList<TmdbCredit>();
    private boolean destroyed;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_person_credits;
    }

    @Override
    protected void init() {
        Intent intent = getIntent();
        Bundle b = intent == null ? null : intent.getExtras();
        personId = b == null ? 0L : b.getLong(EXTRA_PERSON_ID, 0L);
        personName = b == null ? "" : PinText.safe(b.getString(EXTRA_PERSON_NAME, ""));
        mediaType = b == null ? "movie" : PinText.safe(b.getString(EXTRA_MEDIA_TYPE, "movie"));
        if (!"tv".equals(mediaType)) mediaType = "movie";

        bindViews();
        tvTitle.setText((TextUtils.isEmpty(personName) ? "" : personName + " · ")
                + typeLabel() + "作品");
        if (personId <= 0) {
            showCreditsError("作品加载失败");
            return;
        }
        showCreditsLoading();
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                TmdbPerson.Detail detail = null;
                try {
                    detail = TmdbPersonClient.fetchPerson(personId);
                } catch (PinException ignored) {
                } catch (Throwable ignored) {
                }
                final TmdbPerson.Detail result = detail;
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || isFinishing()) return;
                        if (result == null) {
                            showCreditsError("作品加载失败");
                            return;
                        }
                        render(result);
                    }
                });
            }
        });
    }

    private void bindViews() {
        tvTitle = findViewById(R.id.tvCreditsTitle);
        tvEmpty = findViewById(R.id.tvCreditsEmpty);
        tvError = findViewById(R.id.tvCreditsError);
        btnBack = findViewById(R.id.btnCreditsBack);
        btnEmptyBack = findViewById(R.id.btnCreditsEmptyBack);
        llSort = findViewById(R.id.llCreditsSort);
        btnSortHot = findViewById(R.id.btnSortHot);
        btnSortNew = findViewById(R.id.btnSortNew);
        btnSortRating = findViewById(R.id.btnSortRating);
        llError = findViewById(R.id.llCreditsError);
        pbLoading = findViewById(R.id.pbCreditsLoading);
        rvGrid = findViewById(R.id.rvCreditsGrid);

        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                finish();
            }
        });
        btnEmptyBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                finish();
            }
        });

        bindSortButton(btnSortHot, SORT_HOT, btnSortNew, null);
        bindSortButton(btnSortNew, SORT_NEW, btnSortRating, btnSortHot);
        bindSortButton(btnSortRating, SORT_RATING, null, btnSortNew);

        rvGrid.setHasFixedSize(true);
        rvGrid.setLayoutManager(new V7GridLayoutManager(mContext, SPAN_COUNT));
        adapter = new PersonCreditGridAdapter();
        rvGrid.setAdapter(adapter);
        // 从网格按上键进入顶部排序栏，便于遥控器左右切换排序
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
                TmdbCredit c = adapter.getData().get(position);
                if (c == null) return;
                WorkEntry.openFromTmdbCredit(mContext, c, WorkEntry.FROM_PERSON);
            }
        });
    }

    private void bindSortButton(final TextView btn, final int mode, final TextView right, final TextView left) {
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
                    if (right != null) {
                        right.requestFocus();
                    } else {
                        focusFirstGridItem();
                    }
                    return true;
                }
                return false;
            }
        });
    }

    private TextView currentSortButton() {
        if (sortMode == SORT_NEW) return btnSortNew;
        if (sortMode == SORT_RATING) return btnSortRating;
        return btnSortHot;
    }

    private void updateSortUi() {
        TextView[] btns = {btnSortHot, btnSortNew, btnSortRating};
        for (int i = 0; i < btns.length; i++) {
            if (btns[i] == null) continue;
            btns[i].setTextColor(i == sortMode
                    ? getResources().getColor(R.color.color_02F8E1)
                    : getResources().getColor(R.color.color_BBFFFFFF));
        }
    }

    private void applySort(int mode) {
        if (sortMode == mode) return;
        sortMode = mode;
        updateSortUi();
        renderCredits();
    }

    private void renderCredits() {
        List<TmdbCredit> sorted = sortCredits(allCredits, sortMode);
        adapter.setNewData(sorted);
        if (llSort != null) llSort.setVisibility(View.VISIBLE);
        if (btnEmptyBack != null) btnEmptyBack.setVisibility(View.GONE);
        tvEmpty.setVisibility(View.GONE);
        if (sorted.isEmpty()) {
            if (llSort != null) llSort.setVisibility(View.GONE);
            tvEmpty.setText("暂无参演" + typeLabel());
            tvEmpty.setVisibility(View.VISIBLE);
            if (btnEmptyBack != null) {
                btnEmptyBack.setVisibility(View.VISIBLE);
                btnEmptyBack.requestFocus();
            }
            return;
        }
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
        if (destroyed || isFinishing() || rvGrid == null || adapter == null || adapter.getData().isEmpty()) return;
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

    /** 热度（默认）/ 最新 / 高分 排序；无日期排在「最新」末尾。 */
    private static List<TmdbCredit> sortCredits(List<TmdbCredit> src, final int mode) {
        ArrayList<TmdbCredit> out = new ArrayList<TmdbCredit>();
        if (src != null) {
            for (TmdbCredit c : src) {
                if (c != null) out.add(c);
            }
        }
        Collections.sort(out, new Comparator<TmdbCredit>() {
            @Override
            public int compare(TmdbCredit a, TmdbCredit b) {
                if (mode == SORT_NEW) {
                    String da = PinText.safe(a.date);
                    String db = PinText.safe(b.date);
                    if (!da.equals(db)) {
                        if (da.isEmpty()) return 1;
                        if (db.isEmpty()) return -1;
                        return db.compareTo(da);
                    }
                    if (a.popularity != b.popularity) return a.popularity > b.popularity ? -1 : 1;
                    return 0;
                }
                if (mode == SORT_RATING) {
                    if (a.voteAvg != b.voteAvg) return a.voteAvg > b.voteAvg ? -1 : 1;
                    if (a.popularity != b.popularity) return a.popularity > b.popularity ? -1 : 1;
                    if (a.year != b.year) return b.year - a.year;
                    return 0;
                }
                if (a.popularity != b.popularity) return a.popularity > b.popularity ? -1 : 1;
                if (a.voteAvg != b.voteAvg) return a.voteAvg > b.voteAvg ? -1 : 1;
                if (a.year != b.year) return b.year - a.year;
                return 0;
            }
        });
        return out;
    }

    private String typeLabel() {
        return "tv".equals(mediaType) ? "电视剧" : "电影";
    }

    private void showCreditsLoading() {
        pbLoading.setVisibility(View.VISIBLE);
        llError.setVisibility(View.GONE);
        tvEmpty.setVisibility(View.GONE);
    }

    private void showCreditsError(String msg) {
        pbLoading.setVisibility(View.GONE);
        tvEmpty.setVisibility(View.GONE);
        if (btnEmptyBack != null) btnEmptyBack.setVisibility(View.GONE);
        if (llSort != null) llSort.setVisibility(View.GONE);
        tvError.setText(TextUtils.isEmpty(msg) ? "作品加载失败" : msg);
        llError.setVisibility(View.VISIBLE);
        btnBack.requestFocus();
    }

    private void render(final TmdbPerson.Detail d) {
        pbLoading.setVisibility(View.GONE);
        llError.setVisibility(View.GONE);
        String name = TextUtils.isEmpty(d.pickName()) ? personName : d.pickName();
        List<TmdbCredit> credits = "tv".equals(mediaType)
                ? (d.tvCredits == null ? new ArrayList<TmdbCredit>() : d.tvCredits)
                : (d.movieCredits == null ? new ArrayList<TmdbCredit>() : d.movieCredits);
        allCredits = credits;
        tvTitle.setText(name + " · " + typeLabel() + "作品（" + credits.size() + "）");
        sortMode = SORT_HOT;
        updateSortUi();
        renderCredits();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }
}
