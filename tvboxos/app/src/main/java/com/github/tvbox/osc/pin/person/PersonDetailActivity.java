package com.github.tvbox.osc.pin.person;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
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
import com.github.tvbox.osc.ui.dialog.DescDialog;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.ImgUtil;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.2 TMDB 影人详情页：中文名 → 英文名 → 原文名、简介（中文空取 en-US）、
 * 生日 / 出生地 / 已知领域与参演电影 / 电视剧（区分演员 / 导演）。
 */
public class PersonDetailActivity extends BaseActivity {

    private ImageView ivProfile;
    private TextView tvPersonName;
    private TextView tvPersonAltNames;
    private TextView tvPersonInfo;
    private TextView tvPersonBio;
    private TextView tvCreditsHeader;
    private TvRecyclerView rvCredits;
    private ProgressBar pbPersonLoading;
    private View llPersonError;
    private TextView tvPersonError;
    private TextView btnPersonBack;
    private TmdbCreditAdapter creditAdapter;

    private long personId;
    private String initialName = "";
    private boolean destroyed;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_person_detail;
    }

    @Override
    protected void init() {
        Intent intent = getIntent();
        Bundle b = intent == null ? null : intent.getExtras();
        personId = b == null ? 0L : b.getLong(PersonEntry.EXTRA_PERSON_ID, 0L);
        initialName = b == null ? "" : PinText.safe(b.getString(PersonEntry.EXTRA_PERSON_NAME, ""));
        bindViews();
        if (personId <= 0) {
            showError("人物信息加载失败");
            return;
        }
        showPersonLoading();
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
                            showError("人物信息加载失败");
                            return;
                        }
                        render(result);
                    }
                });
            }
        });
    }

    private void bindViews() {
        ivProfile = findViewById(R.id.ivProfile);
        tvPersonName = findViewById(R.id.tvPersonName);
        tvPersonAltNames = findViewById(R.id.tvPersonAltNames);
        tvPersonInfo = findViewById(R.id.tvPersonInfo);
        tvPersonBio = findViewById(R.id.tvPersonBio);
        tvCreditsHeader = findViewById(R.id.tvCreditsHeader);
        rvCredits = findViewById(R.id.rvCredits);
        pbPersonLoading = findViewById(R.id.pbPersonLoading);
        llPersonError = findViewById(R.id.llPersonError);
        tvPersonError = findViewById(R.id.tvPersonError);
        btnPersonBack = findViewById(R.id.btnPersonBack);

        btnPersonBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        tvPersonBio.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String bio = tvPersonBio.getText() == null ? "" : tvPersonBio.getText().toString();
                if (TextUtils.isEmpty(bio) || "暂无简介".equals(bio)) return;
                DescDialog dialog = new DescDialog(mContext);
                dialog.setDescribe(bio);
                dialog.show();
            }
        });

        creditAdapter = new TmdbCreditAdapter();
        rvCredits.setHasFixedSize(false);
        rvCredits.setLayoutManager(new V7LinearLayoutManager(mContext, 1, false));
        rvCredits.setAdapter(creditAdapter);
        creditAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                if (position < 0 || position >= creditAdapter.getData().size()) return;
                Object item = creditAdapter.getData().get(position);
                if (item instanceof TmdbCredit) {
                    WorkEntry.openFromTmdbCredit(mContext, (TmdbCredit) item, WorkEntry.FROM_PERSON);
                }
            }
        });
    }

    private void showPersonLoading() {
        pbPersonLoading.setVisibility(View.VISIBLE);
        llPersonError.setVisibility(View.GONE);
    }

    private void showError(String msg) {
        pbPersonLoading.setVisibility(View.GONE);
        tvPersonError.setText(TextUtils.isEmpty(msg) ? "人物信息加载失败" : msg);
        llPersonError.setVisibility(View.VISIBLE);
        btnPersonBack.requestFocus();
    }

    private void render(final TmdbPerson.Detail d) {
        pbPersonLoading.setVisibility(View.GONE);
        llPersonError.setVisibility(View.GONE);

        List<String> names = d.nameLines();
        tvPersonName.setText(names.isEmpty() ? initialName : names.get(0));
        StringBuilder alt = new StringBuilder();
        for (int i = 1; i < names.size(); i++) {
            if (alt.length() > 0) alt.append('\n');
            alt.append(names.get(i));
        }
        if (alt.length() == 0) {
            tvPersonAltNames.setVisibility(View.GONE);
        } else {
            tvPersonAltNames.setVisibility(View.VISIBLE);
            tvPersonAltNames.setText(alt.toString());
        }

        StringBuilder info = new StringBuilder();
        appendInfo(info, "生日", d.birthday);
        appendInfo(info, "出生地", d.placeOfBirth);
        appendInfo(info, "已知领域", TmdbPerson.departmentLabel(d.knownForDepartment));
        tvPersonInfo.setText(info.toString());

        String bio = d.pickBiography();
        tvPersonBio.setText(TextUtils.isEmpty(bio) ? "暂无简介" : bio);

        String url = TextUtils.isEmpty(d.profilePath) ? "" : (PinConfig.IMG_POSTER_HD + d.profilePath);
        int w = profileWidthPx();
        int h = Math.max(1, Math.round(w * 9f / 16f));
        if (TextUtils.isEmpty(url)) {
            ivProfile.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ivProfile.setImageDrawable(ImgUtil.createTextDrawable(d.pickName()));
        } else {
            ImgUtil.load(url, ivProfile, AutoSizeUtils.mm2px(mContext, 10), w, h,
                    d.pickName(), ImageView.ScaleType.FIT_CENTER);
        }

        creditAdapter.setNewData(TmdbCreditAdapter.buildRows(d.movieCredits, d.tvCredits));
        tvCreditsHeader.setText("参演作品 · 电影 " + d.movieCredits.size()
                + " / 电视剧 " + d.tvCredits.size());
        rvCredits.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing()) return;
                if (creditAdapter.getData().size() <= 1) return;
                // I1：第 0 项是不可聚焦的分区标题，首个可聚焦作品在第 1 项
                rvCredits.setSelectedPosition(1);
                RecyclerView.ViewHolder vh = rvCredits.findViewHolderForAdapterPosition(1);
                View firstCredit = vh == null ? null : vh.itemView;
                if (firstCredit == null || !firstCredit.requestFocus()) {
                    rvCredits.requestFocus();
                }
            }
        });
    }

    /** 左栏（weight 42）16:9 头像区可用宽度，与影片简介页口径一致。 */
    private int profileWidthPx() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int leftW = Math.round(screenW * 0.42f);
        int padding = AutoSizeUtils.mm2px(mContext, 40) + AutoSizeUtils.mm2px(mContext, 20);
        int w = leftW - padding;
        return w < 1 ? 1 : w;
    }

    private static void appendInfo(StringBuilder sb, String label, String value) {
        String v = PinText.safe(value);
        if (v.isEmpty()) return;
        if (sb.length() > 0) sb.append('\n');
        sb.append(label).append("：").append(v);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }
}
