package com.github.tvbox.osc.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.event.ServerEvent;
import com.github.tvbox.osc.pin.content.OwnHomeRepository;
import com.github.tvbox.osc.pin.search.TmdbSearchController;
import com.github.tvbox.osc.ui.dialog.RemoteDialog;
import com.github.tvbox.osc.ui.tv.widget.SearchKeyboard;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.HistoryHelper;
import com.github.tvbox.osc.util.SearchHelper;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lzy.okgo.OkGo;
import com.lzy.okgo.callback.AbsCallback;
import com.lzy.okgo.model.Response;
import com.orhanobut.hawk.Hawk;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 搜索输入页三列布局（v3.1.4 起不再包含旧全源搜索任务机/搜索结果适配器）。
 *
 * <ul>
 *   <li>左列：搜索历史胶囊（按文字宽度换行、ScrollView 兜底 30 条记录）+ 清空按钮；</li>
 *   <li>中列：只读搜索源提示、输入框、搜索/清空、远程搜索/删除、6×6 字母数字键盘；</li>
 *   <li>右列：热门搜索分组榜（电视榜/电影榜/综艺榜），拼音联想时替换为「猜你想搜」；</li>
 *   <li>{@code FAST_SEARCH_MODE=true}（默认）提交后跳 {@link FastSearchActivity}；
 *   {@code FAST_SEARCH_MODE=false} 时隐藏右列热门榜，右侧原地展示
 *   {@code view_tmdb_search_result}，复用同一个 {@link TmdbSearchController}；</li>
 *   <li>结果全部来自 TMDB，静态 {@link #setCheckedSourcesForSearch(HashMap)} 仅为
 *   {@link SearchHelper} 兼容保留。</li>
 * </ul>
 */
public class SearchActivity extends BaseActivity {
    /** 内容库不可用时的兜底热词，按 4/3/3 分入电视榜/电影榜/综艺榜。 */
    private static final String[] DEFAULT_HOT_WORDS = {
            "\u5bb6\u4e1a",
            "\u4e3b\u89d2",
            "\u4f4e\u667a\u5546\u72af\u7f6a",
            "\u82cf\u8d85",
            "\u4e66\u5377\u4e00\u68a6",
            "\u7f8e\u4eba\u4f59",
            "\u85cf\u6d77\u4f20",
            "\u957f\u5b89\u7684\u8354\u679d",
            "\u5e86\u4f59\u5e74",
            "\u51e1\u4eba\u4fee\u4ed9\u4f20"
    };
    private LinearLayout llLayout;
    private FrameLayout tmdbResultContainer;
    private LinearLayout llHistoryWord;
    private LinearLayout llHotWord;
    private GridLayout historyWordGrid;
    private GridLayout hotWordGrid;
    private RemoteDialog remoteDialog;
    private EditText etSearch;
    private TextView tvSearch;
    private TextView tvClear;
    private TextView tvRemoteSearch;
    private TextView tvBackspace;
    private ImageView tvHistoryClear;
    private SearchKeyboard keyboard;
    private TextView tvSearchCheckboxBtn;
    /** v3.1.4：TMDB 直搜结果控制器（仅 FAST_SEARCH_MODE=false 原地模式使用）。 */
    private TmdbSearchController controller;

    private static HashMap<String, String> mCheckSources = null;

    private boolean aggregateSearchMode;
    private boolean aggregateSearchModeInited = false;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_search;
    }

    private static Boolean hasKeyBoard;

    @Override
    protected void init() {
        hasKeyBoard = true;
        initView();
        initData();
    }

    @Override
    protected void onResume() {
        super.onResume();
        requestSearchFocusWhenReady();
        applySearchWordMode();
        if (!aggregateSearchMode) ensureResultController();
        refreshSearchHistoryWords();
        if (aggregateSearchMode && hotGroups != null && !hotGroups.isEmpty()) {
            renderHotSearchGroups(hotGroups);
        }
    }

    private void requestSearchFocusWhenReady() {
        final View focusView = hasKeyBoard ? tvSearch : etSearch;
        if (focusView == null) return;
        focusView.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing()) return;
                focusView.requestFocus();
                focusView.requestFocusFromTouch();
            }
        });
    }

    private void initView() {
        EventBus.getDefault().register(this);
        llLayout = findViewById(R.id.llLayout);
        tmdbResultContainer = findViewById(R.id.tmdbResultContainer);
        llHistoryWord = findViewById(R.id.llHistoryWord);
        llHotWord = findViewById(R.id.llHotWord);
        historyWordGrid = findViewById(R.id.historyWordGrid);
        hotWordGrid = findViewById(R.id.hotWordGrid);
        etSearch = findViewById(R.id.etSearch);
        tvSearch = findViewById(R.id.tvSearch);
        tvSearchCheckboxBtn = findViewById(R.id.tvSearchCheckboxBtn);
        tvClear = findViewById(R.id.tvClear);
        tvRemoteSearch = findViewById(R.id.tvRemoteSearch);
        tvBackspace = findViewById(R.id.tvBackspace);
        keyboard = findViewById(R.id.keyBoardRoot);
        tvHistoryClear = findViewById(R.id.tvHistoryClear);
        applySearchWordMode();

        // v3.1.4：原地模式（FAST_SEARCH_MODE=false）才需要绑定 TMDB 结果视图；
        // 默认聚合模式只做输入 + 热词/历史，跳 FastSearchActivity 整页（G4：避免无谓 inflate）
        if (!aggregateSearchMode) ensureResultController();

        tvHistoryClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                HistoryHelper.clearSearchHistory();
                refreshSearchHistoryWords();
                Toast.makeText(mContext, "已清空搜索历史", Toast.LENGTH_SHORT).show();
            }
        });
        tvSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                hasKeyBoard = true;
                submitSearch();
            }
        });
        tvClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                etSearch.setText("");
                if (!isAggregateSearchMode()) {
                    // G4：原地模式「清空」同时取消在途请求并回到初始空态
                    if (controller != null) controller.reset();
                } else {
                    initData();
                }
            }
        });
        tvRemoteSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                remoteDialog = new RemoteDialog(mContext);
                remoteDialog.show();
            }
        });
        tvBackspace.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                String text = etSearch.getText().toString().trim();
                if (text.length() > 0) {
                    text = text.substring(0, text.length() - 1);
                    etSearch.setText(text);
                }
                if (text.length() > 0) {
                    loadRec(text);
                }
            }
        });

        // 软键盘
        etSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEARCH
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    submitSearch();
                    return true;
                }
                return false;
            }
        });

        // 监听遥控器
        etSearch.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN
                        && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    submitSearch();
                    return true;
                }
                return false;
            }
        });
        keyboard.setOnSearchKeyListener(new SearchKeyboard.OnSearchKeyListener() {
            @Override
            public void onSearchKey(int pos, String key) {
                if (pos >= 0) {
                    String text = etSearch.getText().toString().trim();
                    text += key;
                    etSearch.setText(text);
                    if (text.length() > 0) {
                        loadRec(text);
                    }
                }
            }
        });
    }

    /** 提交搜索：默认跳 TMDB 新结果页；{@code FAST_SEARCH_MODE=false} 时本页原地搜索。 */
    private void submitSearch() {
        String wd = etSearch.getText().toString().trim();
        if (TextUtils.isEmpty(wd)) {
            Toast.makeText(mContext, "输入内容不能为空", Toast.LENGTH_SHORT).show();
            return;
        }
        startSearch(wd);
    }

    private void startSearch(String wd) {
        if (TextUtils.isEmpty(wd)) {
            return;
        }
        if (Hawk.get(HawkConfig.FAST_SEARCH_MODE, true)) {
            Bundle bundle = new Bundle();
            bundle.putString("title", wd);
            jumpActivity(FastSearchActivity.class, bundle);
        } else {
            hiddenImm();
            search(wd);
        }
    }

    private boolean isAggregateSearchMode() {
        return Hawk.get(HawkConfig.FAST_SEARCH_MODE, true);
    }

    /** 显隐互斥：左列历史常驻；聚合模式显示右列热门榜，原地模式显示 TMDB 结果区。 */
    private void applySearchWordMode() {
        boolean aggregateMode = isAggregateSearchMode();
        if (aggregateSearchModeInited && aggregateSearchMode == aggregateMode) {
            return;
        }
        aggregateSearchModeInited = true;
        aggregateSearchMode = aggregateMode;
        llHistoryWord.setVisibility(View.VISIBLE);
        if (aggregateSearchMode) {
            llHotWord.setVisibility(View.VISIBLE);
            llLayout.setVisibility(View.GONE);
            if (hotGroups != null) renderHotSearchGroups(hotGroups);
        } else {
            llHotWord.setVisibility(View.GONE);
            llLayout.setVisibility(View.VISIBLE);
            tvClear.setNextFocusRightId(View.NO_ID);
            ensureResultController();
        }
        refreshSearchHistoryWords();
    }

    /** 左列历史胶囊（按文字宽度换行、ScrollView 支持多条滚动）。 */
    private void refreshSearchHistoryWords() {
        historyWordGrid.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing()) return;
                ArrayList<String> history = Hawk.get(HawkConfig.SEARCH_HISTORY, new ArrayList<String>());
                historyWordGrid.removeAllViews();
                int padding = getResources().getDimensionPixelSize(R.dimen.vs_20);
                int fallbackWidth = Math.max(0, llHistoryWord.getWidth() - padding * 2);
                appendWordRows(historyWordGrid, history, fallbackWidth);
            }
        });
    }

    /**
     * 将词列表按测量宽度自动换行，作为 GridLayout 的横向 row 子视图依次追加。
     * 历史与热门榜共用同款胶囊构造，保证焦点几何上下衔接。
     *
     * @return 本次添加的全部胶囊视图（按添加顺序）
     */
    private List<View> appendWordRows(GridLayout grid, List<String> words, int fallbackWidth) {
        List<View> capsules = new ArrayList<>();
        if (grid == null || words == null || words.isEmpty()) return capsules;
        int itemHeight = getResources().getDimensionPixelSize(R.dimen.vs_50);
        int itemMargin = getResources().getDimensionPixelSize(R.dimen.vs_5);
        int paddingH = getResources().getDimensionPixelSize(R.dimen.vs_10);
        int minWidth = getResources().getDimensionPixelSize(R.dimen.vs_80);
        int availableWidth = grid.getWidth();
        if (availableWidth <= 0) availableWidth = fallbackWidth;
        float textSize = getResources().getDimension(R.dimen.ts_22);
        int textColor = getResources().getColor(R.color.color_FFFFFF);
        LinearLayout row = null;
        int rowWidth = 0;
        for (int i = 0; i < words.size(); i++) {
            final String word = words.get(i);
            if (TextUtils.isEmpty(word)) continue;
            TextView item = new TextView(SearchActivity.this);
            item.setId(View.generateViewId());
            item.setText(word);
            item.setSingleLine(true);
            item.setGravity(Gravity.CENTER);
            item.setIncludeFontPadding(false);
            item.setFocusable(true);
            item.setTextColor(textColor);
            item.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize);
            item.setMinWidth(minWidth);
            item.setPadding(paddingH, 0, paddingH, 0);
            item.setBackgroundResource(R.drawable.shape_user_focus);
            item.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(itemHeight, View.MeasureSpec.EXACTLY));
            int itemWidth = Math.max(minWidth, item.getMeasuredWidth());
            int rowItemWidth = itemWidth + itemMargin * 2;
            if (row == null || (rowWidth > 0 && rowWidth + rowItemWidth > availableWidth)) {
                row = new LinearLayout(SearchActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                GridLayout.LayoutParams rowParams = new GridLayout.LayoutParams(
                        GridLayout.spec(GridLayout.UNDEFINED),
                        GridLayout.spec(GridLayout.UNDEFINED));
                rowParams.width = GridLayout.LayoutParams.MATCH_PARENT;
                rowParams.height = GridLayout.LayoutParams.WRAP_CONTENT;
                grid.addView(row, rowParams);
                rowWidth = 0;
            }
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startSearch(word);
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(itemWidth, itemHeight);
            params.setMargins(itemMargin, itemMargin, itemMargin, itemMargin);
            row.addView(item, params);
            rowWidth += rowItemWidth;
            capsules.add(item);
        }
        return capsules;
    }

    /** 右列热门榜分组渲染：每组标题与该组胶囊行同置 hotWordGrid，组间补 nextFocusUp/Down。 */
    private void renderHotSearchGroups(final List<OwnHomeRepository.HotSearchGroup> data) {
        hotWordGrid.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing()) return;
                hotWordGrid.removeAllViews();
                List<OwnHomeRepository.HotSearchGroup> groups =
                        (data == null || data.isEmpty()) ? defaultHotGroups() : data;
                int paddingRight = getResources().getDimensionPixelSize(R.dimen.vs_20);
                int fallbackWidth = Math.max(0, llHotWord.getWidth() - paddingRight);
                float titleSize = getResources().getDimension(R.dimen.ts_22);
                int titleColor = getResources().getColor(R.color.color_FFFFFF);
                int titleHeight = getResources().getDimensionPixelSize(R.dimen.vs_50);
                int groupGap = getResources().getDimensionPixelSize(R.dimen.vs_10);
                View prevGroupLast = null;
                int firstHotWordId = View.NO_ID;
                for (int g = 0; g < groups.size(); g++) {
                    OwnHomeRepository.HotSearchGroup group = groups.get(g);
                    if (group == null || group.words == null || group.words.isEmpty()) continue;
                    TextView title = new TextView(SearchActivity.this);
                    title.setText(group.title);
                    title.setFocusable(false);
                    title.setGravity(Gravity.CENTER_VERTICAL);
                    title.setIncludeFontPadding(false);
                    title.setTextColor(titleColor);
                    title.setTextSize(TypedValue.COMPLEX_UNIT_PX, titleSize);
                    title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        title.setLetterSpacing(0.08f);
                    }
                    GridLayout.LayoutParams titleParams = new GridLayout.LayoutParams(
                            GridLayout.spec(GridLayout.UNDEFINED),
                            GridLayout.spec(GridLayout.UNDEFINED));
                    titleParams.width = GridLayout.LayoutParams.MATCH_PARENT;
                    titleParams.height = titleHeight;
                    titleParams.topMargin = g == 0 ? 0 : groupGap;
                    hotWordGrid.addView(title, titleParams);

                    List<View> groupCapsules = appendWordRows(hotWordGrid, group.words, fallbackWidth);
                    if (groupCapsules.isEmpty()) continue;
                    View groupFirst = groupCapsules.get(0);
                    View groupLast = groupCapsules.get(groupCapsules.size() - 1);
                    if (prevGroupLast != null) {
                        prevGroupLast.setNextFocusDownId(groupFirst.getId());
                        groupFirst.setNextFocusUpId(prevGroupLast.getId());
                    }
                    if (firstHotWordId == View.NO_ID) firstHotWordId = groupFirst.getId();
                    prevGroupLast = groupLast;
                }
                if (aggregateSearchMode && llHotWord.getVisibility() == View.VISIBLE) {
                    tvClear.setNextFocusRightId(firstHotWordId);
                } else {
                    tvClear.setNextFocusRightId(View.NO_ID);
                }
            }
        });
    }

    /** 拼音联想 */
    private void loadRec(String key) {
        OkGo.get("https://tv.aiseet.atianqi.com/i-tvbin/qtv_video/search/get_search_smart_box")
                .params("format", "json")
                .params("page_num", 0)
                .params("page_size", 20)
                .params("key", key)
                .execute(new AbsCallback() {
                    @Override
                    public void onSuccess(Response response) {
                        try {
                            ArrayList<String> suggestions = new ArrayList<>();
                            String result = (String) response.body();
                            Gson gson = new Gson();
                            JsonElement json = gson.fromJson(result, JsonElement.class);
                            JsonArray groupDataArr = json.getAsJsonObject()
                                    .get("data").getAsJsonObject()
                                    .get("search_data").getAsJsonObject()
                                    .get("vecGroupData").getAsJsonArray()
                                    .get(0).getAsJsonObject()
                                    .get("group_data").getAsJsonArray();
                            for (JsonElement groupDataElement : groupDataArr) {
                                JsonObject groupData = groupDataElement.getAsJsonObject();
                                String keywordTxt = groupData.getAsJsonObject("dtReportInfo")
                                        .getAsJsonObject("reportData")
                                        .get("keyword_txt").getAsString();
                                String word = keywordTxt.trim();
                                if (!word.isEmpty() && !suggestions.contains(word)) {
                                    suggestions.add(word);
                                }
                            }
                            if (aggregateSearchMode && !isFinishing() && !suggestions.isEmpty()) {
                                OwnHomeRepository.HotSearchGroup guess =
                                        new OwnHomeRepository.HotSearchGroup("猜你想搜");
                                guess.words = suggestions;
                                List<OwnHomeRepository.HotSearchGroup> single = new ArrayList<>();
                                single.add(guess);
                                renderHotSearchGroups(single);
                            }
                        } catch (Throwable th) {
                            th.printStackTrace();
                        }
                    }

                    @Override
                    public String convertResponse(okhttp3.Response response) throws Throwable {
                        return response.body().string();
                    }
                });
    }

    private static List<OwnHomeRepository.HotSearchGroup> hotGroups;
    private static boolean hotWordsRequested;

    private static List<OwnHomeRepository.HotSearchGroup> defaultHotGroups() {
        List<OwnHomeRepository.HotSearchGroup> out = new ArrayList<>();
        OwnHomeRepository.HotSearchGroup tv = new OwnHomeRepository.HotSearchGroup("电视榜");
        for (int i = 0; i < 4; i++) tv.words.add(DEFAULT_HOT_WORDS[i]);
        OwnHomeRepository.HotSearchGroup movie = new OwnHomeRepository.HotSearchGroup("电影榜");
        for (int i = 4; i < 7; i++) movie.words.add(DEFAULT_HOT_WORDS[i]);
        OwnHomeRepository.HotSearchGroup variety = new OwnHomeRepository.HotSearchGroup("综艺榜");
        for (int i = 7; i < DEFAULT_HOT_WORDS.length; i++) variety.words.add(DEFAULT_HOT_WORDS[i]);
        out.add(tv);
        out.add(movie);
        out.add(variety);
        return out;
    }

    private void initData() {
        initCheckedSourcesForSearch();
        applySearchWordMode();
        Intent intent = getIntent();
        if (intent != null && intent.hasExtra("title")) {
            String title = intent.getStringExtra("title");
            // 消费一次：清空按钮/后续 initData 不再重复触发跳转或搜索
            intent.removeExtra("title");
            if (!TextUtils.isEmpty(title)) {
                if (Hawk.get(HawkConfig.FAST_SEARCH_MODE, true)) {
                    Bundle bundle = new Bundle();
                    bundle.putString("title", title);
                    jumpActivity(FastSearchActivity.class, bundle);
                } else {
                    search(title);
                }
            }
        }
        refreshSearchHistoryWords();
        if (aggregateSearchMode) {
            renderHotSearchGroups(hotGroups != null ? hotGroups : defaultHotGroups());
            if (!hotWordsRequested) {
                hotWordsRequested = true;
                // v3.1.31：热搜词改读自有内容库 /v1/hot/search（复用缓存，不传 token/uid）
                OwnHomeRepository.loadHotSearchGroups(new OwnHomeRepository.Callback<List<OwnHomeRepository.HotSearchGroup>>() {
                    @Override
                    public void onSuccess(List<OwnHomeRepository.HotSearchGroup> data) {
                        if (data == null || data.isEmpty()) {
                            hotWordsRequested = false;
                            hotGroups = defaultHotGroups();
                        } else {
                            hotGroups = data;
                        }
                        if (aggregateSearchMode && !isFinishing()) {
                            renderHotSearchGroups(hotGroups);
                        }
                    }

                    @Override
                    public void onFailure(String msg) {
                        hotWordsRequested = false;
                        hotGroups = defaultHotGroups();
                        if (aggregateSearchMode && !isFinishing()) {
                            renderHotSearchGroups(hotGroups);
                        }
                    }
                });
            }
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void server(ServerEvent event) {
        if (event.type == ServerEvent.SERVER_SEARCH) {
            String title = (String) event.obj;
            if (TextUtils.isEmpty(title)) return;
            if (Hawk.get(HawkConfig.FAST_SEARCH_MODE, true)) {
                Bundle bundle = new Bundle();
                bundle.putString("title", title);
                jumpActivity(FastSearchActivity.class, bundle);
            } else {
                search(title);
            }
        }
    }

    private void initCheckedSourcesForSearch() {
        try {
            mCheckSources = SearchHelper.getSourcesForSearch();
        } catch (Throwable ignored) {
        }
    }

    /** 兼容旧调用（{@code SearchHelper} 仍会回写）；TMDB 直搜结果不使用指定搜索源。 */
    public static void setCheckedSourcesForSearch(HashMap<String, String> checkedSources) {
        mCheckSources = checkedSources;
    }

    /** 原地模式结果区（G4：仅 FAST_SEARCH_MODE=false 时懒加载 inflate + 绑定控制器）。 */
    private void ensureResultController() {
        if (controller != null || tmdbResultContainer == null) return;
        LayoutInflater.from(mContext).inflate(R.layout.view_tmdb_search_result, tmdbResultContainer, true);
        View resultRoot = tmdbResultContainer.getChildCount() > 0
                ? tmdbResultContainer.getChildAt(0) : null;
        controller = new TmdbSearchController();
        controller.bind(this, resultRoot, null);
    }

    /** 原地模式（{@code FAST_SEARCH_MODE=false}）：结果交给共用 TMDB 控制器（历史在控制器内写）。 */
    private void search(String title) {
        if (TextUtils.isEmpty(title)) return;
        if (remoteDialog != null) {
            remoteDialog.dismiss();
            remoteDialog = null;
        }
        hiddenImm();
        etSearch.setText(title);
        ensureResultController();
        if (controller != null) {
            controller.search(title);
        }
    }

    @Override
    protected void onDestroy() {
        if (controller != null) controller.destroy();
        controller = null;
        super.onDestroy();
        if (remoteDialog != null) {
            try {
                remoteDialog.dismiss();
            } catch (Throwable ignored) {
            }
            remoteDialog = null;
        }
        EventBus.getDefault().unregister(this);
    }

    private void hiddenImm() {
        InputMethodManager imm = (InputMethodManager) mContext.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(etSearch.getWindowToken(), 0);
        }
    }
}
