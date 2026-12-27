package com.github.tvbox.osc.pin.person;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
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
import java.util.List;

/**
 * v3.1.6 人物全部作品页：电影 / 电视剧参演作品全量展示为海报铺满屏幕的 7 列网格，支持遥控器上下左右移动。
 * 由人物简介页右栏「全部」卡片进入；点击海报进影片简介页。
 */
public class PersonCreditsActivity extends BaseActivity {

    public static final String EXTRA_PERSON_ID = "person_id";
    public static final String EXTRA_PERSON_NAME = "person_name";
    public static final String EXTRA_MEDIA_TYPE = "media_type";

    private static final int SPAN_COUNT = 7;

    private TextView tvTitle;
    private TextView tvEmpty;
    private TextView tvError;
    private TextView btnBack;
    private View llError;
    private ProgressBar pbLoading;
    private TvRecyclerView rvGrid;
    private PersonCreditGridAdapter adapter;

    private long personId;
    private String personName = "";
    private String mediaType = "movie";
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
        llError = findViewById(R.id.llCreditsError);
        pbLoading = findViewById(R.id.pbCreditsLoading);
        rvGrid = findViewById(R.id.rvCreditsGrid);

        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        rvGrid.setHasFixedSize(true);
        rvGrid.setLayoutManager(new V7GridLayoutManager(mContext, SPAN_COUNT));
        adapter = new PersonCreditGridAdapter();
        rvGrid.setAdapter(adapter);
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
        tvError.setText(TextUtils.isEmpty(msg) ? "作品加载失败" : msg);
        llError.setVisibility(View.VISIBLE);
        btnBack.requestFocus();
    }

    private void render(final TmdbPerson.Detail d) {
        pbLoading.setVisibility(View.GONE);
        llError.setVisibility(View.GONE);
        String name = TextUtils.isEmpty(d.pickName()) ? personName : d.pickName();
        final List<TmdbCredit> credits = "tv".equals(mediaType)
                ? (d.tvCredits == null ? new ArrayList<TmdbCredit>() : d.tvCredits)
                : (d.movieCredits == null ? new ArrayList<TmdbCredit>() : d.movieCredits);
        tvTitle.setText(name + " · " + typeLabel() + "作品（" + credits.size() + "）");
        if (credits.isEmpty()) {
            adapter.setNewData(new ArrayList<TmdbCredit>());
            tvEmpty.setText("暂无参演" + typeLabel());
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvEmpty.setVisibility(View.GONE);
        adapter.setNewData(new ArrayList<TmdbCredit>(credits));
        rvGrid.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing() || adapter.getData().isEmpty()) return;
                rvGrid.setSelectedPosition(0);
                RecyclerView.ViewHolder vh = rvGrid.findViewHolderForAdapterPosition(0);
                View first = vh == null ? null : vh.itemView;
                if (first != null && first.requestFocus()) return;
                rvGrid.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || isFinishing() || adapter.getData().isEmpty()) return;
                        rvGrid.setSelectedPosition(0);
                        RecyclerView.ViewHolder vh2 = rvGrid.findViewHolderForAdapterPosition(0);
                        View f2 = vh2 == null ? null : vh2.itemView;
                        if (f2 != null) f2.requestFocus();
                    }
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }
}
