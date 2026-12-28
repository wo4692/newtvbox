package com.github.tvbox.osc.pin.person;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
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
import com.github.tvbox.osc.util.ImgUtil;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * v3.1.6 TMDB 影人详情页：
 * 左栏资料 + 完整简介（可聚焦 ScrollView，遥控器上下键滚动，不再截断）；
 * 右栏上半「电影代表作」、右下「电视剧代表作」，各一行横向卡片（最多 3 部代表作 + 末尾「全部」），
 * 点击「全部」进入 {@link PersonCreditsActivity} 全屏海报网格页；
 * 左右键在左栏与右栏间切换，上下键在电影 / 电视剧两区之间移动。
 */
public class PersonDetailActivity extends BaseActivity {

    private ScrollView leftScroll;
    private ImageView ivProfile;
    private TextView tvPersonName;
    private TextView tvPersonAltNames;
    private TextView tvPersonInfo;
    private TextView tvPersonBio;
    private TextView tvMovieHeader;
    private TextView tvTvHeader;
    private TextView tvMovieEmpty;
    private TextView tvTvEmpty;
    private TvRecyclerView rvMovies;
    private TvRecyclerView rvTvs;
    private ProgressBar pbPersonLoading;
    private View llPersonError;
    private TextView tvPersonError;
    private TextView btnPersonBack;

    private PersonWorkAdapter movieAdapter;
    private PersonWorkAdapter tvAdapter;

    private long personId;
    private String initialName = "";
    private String currentName = "";
    private boolean destroyed;

    /** 每个分区最多展示的代表作数量。 */
    private static final int TOP_CREDITS = 3;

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
        currentName = initialName;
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
        leftScroll = findViewById(R.id.leftScroll);
        ivProfile = findViewById(R.id.ivProfile);
        tvPersonName = findViewById(R.id.tvPersonName);
        tvPersonAltNames = findViewById(R.id.tvPersonAltNames);
        tvPersonInfo = findViewById(R.id.tvPersonInfo);
        tvPersonBio = findViewById(R.id.tvPersonBio);
        tvMovieHeader = findViewById(R.id.tvMovieHeader);
        tvTvHeader = findViewById(R.id.tvTvHeader);
        tvMovieEmpty = findViewById(R.id.tvMovieEmpty);
        tvTvEmpty = findViewById(R.id.tvTvEmpty);
        rvMovies = findViewById(R.id.rvPersonMovies);
        rvTvs = findViewById(R.id.rvPersonTvs);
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

        movieAdapter = new PersonWorkAdapter();
        tvAdapter = new PersonWorkAdapter();
        setupCreditsList(rvMovies, movieAdapter, "movie");
        setupCreditsList(rvTvs, tvAdapter, "tv");

        // 左栏：获得焦点后上下键直接滚动简介（滚到端点也不让焦点跳走）
        final int scrollStep = AutoSizeUtils.mm2px(mContext, 120);
        leftScroll.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    leftScroll.scrollBy(0, scrollStep);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    leftScroll.scrollBy(0, -scrollStep);
                    return true;
                }
                return false;
            }
        });

        // 遥控器焦点：左键进入左栏滚动区；上下键在电影 / 电视剧两区之间切换
        rvMovies.setOnInBorderKeyEventListener(new TvRecyclerView.OnInBorderKeyEventListener() {
            @Override
            public boolean onInBorderKeyEvent(int direction, View focused) {
                if (direction == View.FOCUS_LEFT) {
                    leftScroll.requestFocus();
                    return true;
                }
                if (direction == View.FOCUS_DOWN && tvAdapter != null && !tvAdapter.getData().isEmpty()) {
                    focusFirstWithRetry(rvTvs);
                    return true;
                }
                return false;
            }
        });
        rvTvs.setOnInBorderKeyEventListener(new TvRecyclerView.OnInBorderKeyEventListener() {
            @Override
            public boolean onInBorderKeyEvent(int direction, View focused) {
                if (direction == View.FOCUS_LEFT) {
                    leftScroll.requestFocus();
                    return true;
                }
                if (direction == View.FOCUS_UP && movieAdapter != null && !movieAdapter.getData().isEmpty()) {
                    focusFirstWithRetry(rvMovies);
                    return true;
                }
                return false;
            }
        });
    }

    /** 聚焦横向列表首项；列表项尚未挂载时 post 一次重试（避免首次方向键被吞）。 */
    private void focusFirstWithRetry(final TvRecyclerView rv) {
        if (focusFirst(rv)) return;
        if (rv == null) return;
        rv.post(new Runnable() {
            @Override
            public void run() {
                if (!destroyed && !isFinishing()) focusFirst(rv);
            }
        });
    }

    private void setupCreditsList(final TvRecyclerView rv, final PersonWorkAdapter adapter, final String mediaType) {
        rv.setHasFixedSize(false);
        rv.setLayoutManager(new V7LinearLayoutManager(mContext, 0, false));
        rv.setAdapter(adapter);
        rv.setNextFocusLeftId(R.id.leftScroll);
        adapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter a, View view, int position) {
                FastClickCheckUtil.check(view);
                if (destroyed || position < 0 || position >= adapter.getData().size()) return;
                PersonWorkAdapter.Row row = adapter.getData().get(position);
                if (row == null) return;
                if (row.type == PersonWorkAdapter.TYPE_ALL) {
                    PersonEntry.openCredits(mContext, personId,
                            TextUtils.isEmpty(currentName) ? initialName : currentName, mediaType);
                } else if (row.type == PersonWorkAdapter.TYPE_WORK && row.credit != null) {
                    WorkEntry.openFromTmdbCredit(mContext, row.credit, WorkEntry.FROM_PERSON);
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
        String displayName = names.isEmpty() ? initialName : names.get(0);
        currentName = displayName;
        tvPersonName.setText(displayName);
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

        // v3.1.6：简介全文展示（不再 maxLines 截断），左栏 ScrollView 获得焦点后可用上下键滚动
        String bio = d.pickBiography();
        tvPersonBio.setText(TextUtils.isEmpty(bio) ? "暂无简介" : bio);
        leftScroll.post(new Runnable() {
            @Override
            public void run() {
                if (!destroyed && !isFinishing() && leftScroll != null) leftScroll.scrollTo(0, 0);
            }
        });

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

        int movieN = bindSection(movieAdapter, rvMovies, tvMovieHeader, tvMovieEmpty,
                "电影代表作", tvEmptyFor("movie"), d.movieCredits);
        int tvN = bindSection(tvAdapter, rvTvs, tvTvHeader, tvTvEmpty,
                "电视剧代表作", tvEmptyFor("tv"), d.tvCredits);

        // 焦点链：左栏按右键进入有内容的右栏分区（上下切换由 OnInBorderKeyEventListener 负责）
        leftScroll.setNextFocusRightId(movieN > 0 ? R.id.rvPersonMovies
                : (tvN > 0 ? R.id.rvPersonTvs : View.NO_ID));

        final boolean hasMovie = movieN > 0;
        final boolean hasTv = tvN > 0;
        rvMovies.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing()) return;
                if (hasMovie) {
                    if (!focusFirst(rvMovies)) rvMovies.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!destroyed && !isFinishing()) focusFirst(rvMovies);
                        }
                    });
                } else if (hasTv) {
                    if (!focusFirst(rvTvs)) rvTvs.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!destroyed && !isFinishing()) focusFirst(rvTvs);
                        }
                    });
                } else {
                    leftScroll.requestFocus();
                }
            }
        });
    }

    private static String tvEmptyFor(String mediaType) {
        return "tv".equals(mediaType) ? "暂无参演电视剧" : "暂无参演电影";
    }

    /**
     * 绑定一个分区：标题「电影代表作（N）」/「电视剧代表作（N）」，行数据 = 前 3 部代表作 + 末尾「全部」。
     *
     * @return 该分区作品总数
     */
    private int bindSection(PersonWorkAdapter adapter, TvRecyclerView rv, TextView header, TextView empty,
                            String title, String emptyText, List<TmdbCredit> credits) {
        int n = credits == null ? 0 : credits.size();
        header.setText(title + "（" + n + "）");
        if (n == 0) {
            adapter.setNewData(new ArrayList<PersonWorkAdapter.Row>());
            rv.setVisibility(View.GONE);
            empty.setText(emptyText);
            empty.setVisibility(View.VISIBLE);
            return 0;
        }
        List<PersonWorkAdapter.Row> rows = new ArrayList<PersonWorkAdapter.Row>();
        for (int i = 0; i < n && i < TOP_CREDITS; i++) {
            TmdbCredit c = credits.get(i);
            if (c != null) rows.add(PersonWorkAdapter.Row.work(c));
        }
        // v3.1.11：作品数不超过代表作上限时无需「全部」入口，避免多余卡片
        if (n > TOP_CREDITS) rows.add(PersonWorkAdapter.Row.all(n));
        adapter.setNewData(rows);
        rv.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        return n;
    }

    /** 聚焦横向列表第一个卡片：setSelectedPosition + 直接对 itemView requestFocus，失败时重试一次。 */
    private static boolean focusFirst(TvRecyclerView rv) {
        if (rv == null || rv.getAdapter() == null || rv.getAdapter().getItemCount() <= 0) return false;
        rv.setSelectedPosition(0);
        RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(0);
        View first = vh == null ? null : vh.itemView;
        if (first != null && first.requestFocus()) return true;
        try {
            rv.setSelection(0);
        } catch (Throwable ignored) {
        }
        return false;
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
        leftScroll = null;
        super.onDestroy();
    }
}
