package com.github.tvbox.osc.pin.ui;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.api.PinRepository;
import com.github.tvbox.osc.pin.entry.WorkEntry;
import com.github.tvbox.osc.pin.model.PinFilterQuery;
import com.github.tvbox.osc.pin.model.PinFilterResult;
import com.github.tvbox.osc.pin.model.PinFilterState;
import com.github.tvbox.osc.pin.model.PinGenreDictionary;
import com.github.tvbox.osc.pin.model.PinGenreOption;
import com.github.tvbox.osc.pin.model.PinWork;
import com.github.tvbox.osc.pin.ui.adapter.PinChipAdapter;
import com.github.tvbox.osc.pin.ui.adapter.PinLabelAdapter;
import com.github.tvbox.osc.pin.ui.adapter.WorkCardAdapter;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 片库筛选页：频道 电影/剧集/综艺/动画 + 动态题材字典 + 评分下限 + 排序 + 分页。
 *
 * <p>硬约束：电影用 17 个中文题材名，剧集/综艺/动画用 /v1/works/options 的数字题材 ID，
 * <b>绝不混用</b>；切频道清空已选 + 重置分页 + 重拉字典；多选 AND（genre_mode=and）；
 * 评分下限 不限/≥6/≥7/≥8/≥9（剧集类仅 ≥6，绝不传 &lt;6 或 +0.1）；
 * 排序按频道区分（电影 rating/hot/year，剧集类 score/year/popularity.desc）。</p>
 */
public class PinFilterActivity extends BaseActivity {

    private TvRecyclerView rvChannel;
    private TvRecyclerView rvGenre;
    private TvRecyclerView rvScore;
    private TvRecyclerView rvSort;
    private TvRecyclerView rvResult;
    private TextView tvResultCount;
    private TextView tvResultEmpty;
    private TextView tvLoadMore;
    private TextView tvGenreLabel;
    private ProgressBar pbFilterLoading;

    private PinLabelAdapter channelAdapter;
    private PinChipAdapter genreAdapter;
    private PinLabelAdapter scoreAdapter;
    private PinLabelAdapter sortAdapter;
    private WorkCardAdapter resultAdapter;

    private final PinFilterState state = new PinFilterState();
    private List<PinGenreOption> genres = new ArrayList<>();
    private int requestSeq = 0;
    private boolean destroyed;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_pin_filter;
    }

    @Override
    protected void init() {
        rvChannel = findViewById(R.id.rvChannel);
        rvGenre = findViewById(R.id.rvGenre);
        rvScore = findViewById(R.id.rvScore);
        rvSort = findViewById(R.id.rvSort);
        rvResult = findViewById(R.id.rvResult);
        tvResultCount = findViewById(R.id.tvResultCount);
        tvResultEmpty = findViewById(R.id.tvResultEmpty);
        tvLoadMore = findViewById(R.id.tvLoadMore);
        tvGenreLabel = findViewById(R.id.tvGenreLabel);
        pbFilterLoading = findViewById(R.id.pbFilterLoading);

        state.channel = PinConfig.normalizeChannel(Hawk.get(HawkConfig.PIN_FILTER_CHANNEL, PinConfig.CH_MOVIE));
        state.sortIndex = 0;
        state.scoreOption = 0;

        setupChannelTabs();
        setupGenreList();
        setupScoreRow();
        setupSortRow();
        setupResultGrid();
        setupLoadMore();
        bindFocusChain();
        reloadChannel(true);
    }

    private void setupChannelTabs() {
        rvChannel.setHasFixedSize(true);
        rvChannel.setLayoutManager(new V7LinearLayoutManager(mContext, 0, false));
        channelAdapter = new PinLabelAdapter();
        rvChannel.setAdapter(channelAdapter);
        List<String> labels = new ArrayList<>();
        for (String label : PinConfig.CHANNEL_LABELS) labels.add(label);
        int index = 0;
        for (int i = 0; i < PinConfig.CHANNELS.length; i++) {
            if (PinConfig.CHANNELS[i].equals(state.channel)) index = i;
        }
        channelAdapter.setLabels(labels, index);
        channelAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                if (position < 0 || position >= PinConfig.CHANNELS.length) return;
                String next = PinConfig.CHANNELS[position];
                if (next.equals(state.channel)) return;
                state.switchChannel(next);
                Hawk.put(HawkConfig.PIN_FILTER_CHANNEL, state.channel);
                channelAdapter.setSelectedIndex(position);
                sortAdapter.setLabels(sortLabels(), state.sortIndex);
                scoreAdapter.setSelectedIndex(indexOfScore(state.scoreOption));
                genreAdapter.setSelected(new ArrayList<PinGenreOption>());
                resultAdapter.setNewData(new ArrayList<PinWork>());
                reloadChannel(true);
            }
        });
    }

    private void setupGenreList() {
        rvGenre.setHasFixedSize(false);
        rvGenre.setLayoutManager(new V7GridLayoutManager(mContext, 2));
        genreAdapter = new PinChipAdapter();
        rvGenre.setAdapter(genreAdapter);
        genreAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                if (position < 0 || position >= genres.size()) return;
                PinGenreOption option = genres.get(position);
                state.toggleGenre(option);
                genreAdapter.toggleLocal(option);
                refreshFirstPage();
            }
        });
        tvGenreLabel.setText("题材（多选 · 交集）");
    }

    private void setupScoreRow() {
        rvScore.setHasFixedSize(true);
        rvScore.setLayoutManager(new V7LinearLayoutManager(mContext, 0, false));
        scoreAdapter = new PinLabelAdapter();
        rvScore.setAdapter(scoreAdapter);
        List<String> labels = new ArrayList<>();
        for (String label : PinConfig.SCORE_LABELS) labels.add(label);
        scoreAdapter.setLabels(labels, 0);
        scoreAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                if (position < 0 || position >= PinConfig.SCORE_OPTIONS.length) return;
                state.scoreOption = PinConfig.SCORE_OPTIONS[position];
                scoreAdapter.setSelectedIndex(position);
                refreshFirstPage();
            }
        });
    }

    private void setupSortRow() {
        rvSort.setHasFixedSize(true);
        rvSort.setLayoutManager(new V7LinearLayoutManager(mContext, 0, false));
        sortAdapter = new PinLabelAdapter();
        rvSort.setAdapter(sortAdapter);
        sortAdapter.setLabels(sortLabels(), state.sortIndex);
        sortAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                if (position < 0 || position >= PinConfig.sortsFor(state.channel).length) return;
                state.sortIndex = position;
                sortAdapter.setSelectedIndex(position);
                refreshFirstPage();
            }
        });
    }

    private void setupResultGrid() {
        rvResult.setHasFixedSize(false);
        rvResult.setLayoutManager(new V7GridLayoutManager(mContext, 4));
        resultAdapter = new WorkCardAdapter();
        rvResult.setAdapter(resultAdapter);
        resultAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                if (position < 0 || position >= resultAdapter.getData().size()) return;
                PinWork work = resultAdapter.getData().get(position);
                WorkEntry.openFromPin(mContext, work, WorkEntry.FROM_FILTER);
            }
        });
    }

    private void setupLoadMore() {
        tvLoadMore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadNextPage();
            }
        });
    }

    /** 焦点链：频道 → 题材 → 评分 → 排序 → 结果 → 加载更多（两端闭合）。 */
    private void bindFocusChain() {
        rvChannel.setNextFocusDownId(R.id.rvGenre);
        rvGenre.setNextFocusDownId(R.id.rvScore);
        rvGenre.setNextFocusUpId(R.id.rvChannel);
        rvGenre.setNextFocusRightId(R.id.rvResult);
        rvScore.setNextFocusDownId(R.id.rvSort);
        rvScore.setNextFocusUpId(R.id.rvGenre);
        rvScore.setNextFocusRightId(R.id.rvResult);
        rvSort.setNextFocusDownId(R.id.rvResult);
        rvSort.setNextFocusUpId(R.id.rvScore);
        rvSort.setNextFocusRightId(R.id.rvResult);
        rvResult.setNextFocusUpId(R.id.rvChannel);
        rvResult.setNextFocusLeftId(R.id.rvGenre);
        rvResult.setNextFocusDownId(R.id.tvLoadMore);
        tvLoadMore.setNextFocusUpId(R.id.rvResult);
        tvLoadMore.setNextFocusLeftId(R.id.rvSort);
    }

    private List<String> sortLabels() {
        List<String> labels = new ArrayList<>();
        for (String label : PinConfig.sortLabelsFor(state.channel)) labels.add(label);
        return labels;
    }

    private int indexOfScore(int scoreOption) {
        for (int i = 0; i < PinConfig.SCORE_OPTIONS.length; i++) {
            if (PinConfig.SCORE_OPTIONS[i] == scoreOption) return i;
        }
        return 0;
    }

    // ---------------- 数据 ----------------

    private void reloadChannel(boolean reloadGenres) {
        if (reloadGenres) {
            genres = new ArrayList<>();
            genreAdapter.setNewData(new ArrayList<PinGenreOption>());
            tvGenreLabel.setText("题材（多选 · 交集）· 加载中…");
            PinRepository.warmGenreDictionary(state.channel);
            final String channel = state.channel;
            // 审查 I2：优先内存/Hawk(7 天 TTL) 缓存，缓存未命中或过期才走网络
            PinRepository.genres(channel, false, new PinRepository.GenreCallback() {
                @Override
                public void onResult(List<PinGenreOption> options, boolean fromCache, PinException error) {
                    if (destroyed || isFinishing()) return;
                    if (!channel.equals(state.channel)) return;
                    if (options == null || options.isEmpty()) {
                        tvGenreLabel.setText("题材（字典获取失败）");
                        genres = new ArrayList<>();
                        genreAdapter.setNewData(new ArrayList<PinGenreOption>());
                        refreshFirstPage();
                        return;
                    }
                    genres = new ArrayList<>(options);
                    genreAdapter.setSelected(state.selectedGenres);
                    genreAdapter.setNewData(new ArrayList<>(genres));
                    PinGenreDictionary.put(channel, genres);
                    tvGenreLabel.setText("题材（多选 · 交集）· " + genres.size() + " 项");
                    refreshFirstPage();
                }
            });
        }
    }

    private void refreshFirstPage() {
        state.offset = 0;
        state.hasMore = false;
        resultAdapter.setNewData(new ArrayList<PinWork>());
        loadPage(true);
    }

    private void loadNextPage() {
        if (state.loading) return;
        if (!state.hasMore) {
            Toast.makeText(mContext, "没有更多了", Toast.LENGTH_SHORT).show();
            return;
        }
        loadPage(false);
    }

    private void loadPage(final boolean reset) {
        final int seq = ++requestSeq;
        state.loading = true;
        pbFilterLoading.setVisibility(View.VISIBLE);
        tvResultEmpty.setVisibility(View.GONE);
        tvLoadMore.setText("加载中…");
        final PinFilterQuery query = state.buildQuery();
        PinRepository.filter(query, new PinRepository.FilterCallback() {
            @Override
            public void onResult(PinFilterResult result, PinException error) {
                if (destroyed || isFinishing()) return;
                if (seq != requestSeq) return;
                state.loading = false;
                pbFilterLoading.setVisibility(View.GONE);
                if (result == null) {
                    String reason = com.github.tvbox.osc.pin.PinText.friendlyError(
                            error == null ? "" : error.getMessage(), "网络或服务异常，请重试");
                    if (reset) {
                        resultAdapter.setNewData(new ArrayList<PinWork>());
                        tvResultCount.setText("共 0 条");
                        tvResultEmpty.setVisibility(View.VISIBLE);
                        tvResultEmpty.setText("加载失败：" + reason);
                    } else {
                        // 审查 Q5：加载更多失败也要有提示，并恢复按钮可再次点击
                        Toast.makeText(mContext, "加载更多失败：" + reason, Toast.LENGTH_SHORT).show();
                    }
                    tvLoadMore.setText(state.hasMore ? "加载更多" : "没有更多了");
                    return;
                }
                state.total = result.total;
                state.hasMore = result.hasMore;
                state.offset = result.nextOffset;
                if (reset) {
                    resultAdapter.setNewData(new ArrayList<PinWork>(result.items));
                } else if (!result.items.isEmpty()) {
                    resultAdapter.addData(new ArrayList<PinWork>(result.items));
                }
                tvResultCount.setText("共 " + state.total + " 条");
                if (resultAdapter.getData().isEmpty()) {
                    tvResultEmpty.setVisibility(View.VISIBLE);
                    tvResultEmpty.setText("暂无符合条件的影片");
                } else {
                    tvResultEmpty.setVisibility(View.GONE);
                }
                tvLoadMore.setText(state.hasMore ? "加载更多" : "没有更多了");
                if (reset) focusResult();
            }
        });
    }

    private void focusResult() {
        rvResult.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing()) return;
                if (resultAdapter.getData().isEmpty()) {
                    rvGenre.requestFocus();
                    return;
                }
                rvResult.setSelectedPosition(0);
                View child = rvResult.getChildAt(0);
                if (child != null) child.requestFocus();
                else rvResult.requestFocus();
            }
        });
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        requestSeq++;
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        super.onBackPressed();
    }

    /** 供测试/调试：当前查询（不应出现 score_min < 6 的非电影请求）。 */
    @androidx.annotation.VisibleForTesting
    public PinFilterQuery debugQuery() {
        return state.buildQuery();
    }

    /** 供测试/调试：频道。 */
    @androidx.annotation.VisibleForTesting
    public String currentChannel() {
        return state.channel;
    }

    @androidx.annotation.VisibleForTesting
    public boolean isGenreDictEmpty() {
        return genres == null || genres.isEmpty();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    private static String safe(String s) {
        return TextUtils.isEmpty(s) ? "" : s;
    }
}
