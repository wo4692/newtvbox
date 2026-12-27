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

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.event.ServerEvent;
import com.github.tvbox.osc.pin.search.TmdbSearchController;
import com.github.tvbox.osc.ui.adapter.PinyinAdapter;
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
import com.google.gson.JsonParser;
import com.lzy.okgo.OkGo;
import com.lzy.okgo.callback.AbsCallback;
import com.lzy.okgo.model.Response;
import com.orhanobut.hawk.Hawk;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * 搜索输入页（v3.1.4 起不再包含旧全源搜索任务机/搜索结果适配器）。
 *
 * <ul>
 *   <li>{@code FAST_SEARCH_MODE=true}（默认）：只做输入 + 热词/历史，提交后跳
 *   {@link FastSearchActivity}（TMDB 直搜新结果页），本页不启动任何搜索任务；</li>
 *   <li>{@code FAST_SEARCH_MODE=false}：本页右侧原地展示 {@code view_tmdb_search_result}，
 *   复用同一个 {@link TmdbSearchController}（不弹新页）；</li>
 *   <li>「指定搜索源」按钮已隐藏（结果全部来自 TMDB，已无多源逐站搜索）；静态
 *   {@link #setCheckedSourcesForSearch(HashMap)} 仅为 {@link SearchHelper} 兼容保留；</li>
 *   <li>{@code SEARCH_VIEW} 设置项保留但不再影响新结果页（新结果页固定为 4 列影视网格 +
 *   影人横条，不再有旧 lite/normal 列表样式）。</li>
 * </ul>
 */
public class SearchActivity extends BaseActivity {
    private static final String HOT_SEARCH_URL = "https://movie.douban.com/j/search_subjects?type=tv&tag=%E7%83%AD%E9%97%A8&sort=recommend&page_limit=20&page_start=0";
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
    private TvRecyclerView mGridViewWord;
    private GridLayout historyWordGrid;
    private RemoteDialog remoteDialog;
    private EditText etSearch;
    private TextView tvSearch;
    private TextView tvClear;
    private ImageView tvHistoryClear;
    private SearchKeyboard keyboard;
    private PinyinAdapter wordAdapter;
    private PinyinAdapter hotWordAdapter;
    private TextView tvSearchCheckboxBtn;
    private TextView wordsSwitch;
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
        if (aggregateSearchMode) {
            refreshSearchHistoryWords();
            if (hots != null && !hots.isEmpty()) {
                hotWordAdapter.setNewData(hots);
            }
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
        etSearch = findViewById(R.id.etSearch);
        tvSearch = findViewById(R.id.tvSearch);
        tvSearchCheckboxBtn = findViewById(R.id.tvSearchCheckboxBtn);
        tvClear = findViewById(R.id.tvClear);
        keyboard = findViewById(R.id.keyBoardRoot);
        mGridViewWord = findViewById(R.id.mGridViewWord);
        historyWordGrid = findViewById(R.id.historyWordGrid);
        tvHistoryClear = findViewById(R.id.tvHistoryClear);
        mGridViewWord.setHasFixedSize(true);
        mGridViewWord.setLayoutManager(new V7LinearLayoutManager(this.mContext, 1, false));
        wordAdapter = new PinyinAdapter();
        hotWordAdapter = new PinyinAdapter();
        wordsSwitch = findViewById(R.id.wordSwitch);
        applySearchWordMode();
        wordAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                startSearch(wordAdapter.getItem(position));
            }
        });
        hotWordAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                startSearch(hotWordAdapter.getItem(position));
            }
        });

        // v3.1.4：原地模式（FAST_SEARCH_MODE=false）才需要绑定 TMDB 结果视图；
        // 默认聚合模式只做输入 + 热词/历史，跳 FastSearchActivity 整页（G4：避免无谓 inflate）
        if (!aggregateSearchMode) ensureResultController();

        // v3.1.4：指定搜索源对新结果页无效（全部结果来自 TMDB），隐藏按钮且不再注册弹窗
        if (tvSearchCheckboxBtn != null) tvSearchCheckboxBtn.setVisibility(View.GONE);

        wordsSwitch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (aggregateSearchMode) {
                    return;
                }
                FastClickCheckUtil.check(v);
                String wd = wordsSwitch.getText().toString().trim();
                if (wd.contains("热词")) {
                    ArrayList<String> hisWord = Hawk.get(HawkConfig.SEARCH_HISTORY, new ArrayList<String>());
                    if (hisWord.isEmpty()) {
                        Toast.makeText(mContext, "暂无历史搜索", Toast.LENGTH_SHORT).show();
                    } else {
                        wordsSwitch.setText("历史 搜索");
                        wordAdapter.setNewData(hisWord);
                    }
                }
                if (wd.equals("历史 搜索")) {
                    wordsSwitch.setText("热词 搜索");
                    if (hots != null && !hots.isEmpty()) {
                        wordAdapter.setNewData(hots);
                    }
                }
            }
        });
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
                if (pos > 1) {
                    String text = etSearch.getText().toString().trim();
                    text += key;
                    etSearch.setText(text);
                    if (text.length() > 0) {
                        loadRec(text);
                    }
                } else if (pos == 1) {
                    String text = etSearch.getText().toString().trim();
                    if (text.length() > 0) {
                        text = text.substring(0, text.length() - 1);
                        etSearch.setText(text);
                    }
                    if (text.length() > 0) {
                        loadRec(text);
                    }
                } else if (pos == 0) {
                    remoteDialog = new RemoteDialog(mContext);
                    remoteDialog.show();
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

    private void setAggregateHotTitle() {
        wordsSwitch.setText("热  门");
        wordsSwitch.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.ts_22));
        wordsSwitch.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            wordsSwitch.setLetterSpacing(0.08f);
        }
    }

    private void setNormalWordTitle() {
        wordsSwitch.setText("热词 | 历史");
        wordsSwitch.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.ts_20));
        wordsSwitch.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            wordsSwitch.setLetterSpacing(0f);
        }
    }

    private void applySearchWordMode() {
        boolean aggregateMode = isAggregateSearchMode();
        if (aggregateSearchModeInited && aggregateSearchMode == aggregateMode) {
            return;
        }
        aggregateSearchModeInited = true;
        aggregateSearchMode = aggregateMode;
        if (aggregateSearchMode) {
            llHistoryWord.setVisibility(View.VISIBLE);
            llLayout.setVisibility(View.GONE);
            setAggregateHotTitle();
            wordsSwitch.setFocusable(false);
            wordsSwitch.setBackground(null);
            mGridViewWord.setAdapter(hotWordAdapter);
            refreshSearchHistoryWords();
        } else {
            llHistoryWord.setVisibility(View.GONE);
            llLayout.setVisibility(View.VISIBLE);
            setNormalWordTitle();
            wordsSwitch.setFocusable(true);
            wordsSwitch.setBackgroundResource(R.drawable.shape_user_focus);
            mGridViewWord.setAdapter(wordAdapter);
            ensureResultController();
        }
    }

    private void setHotWordsData(ArrayList<String> data) {
        if (aggregateSearchMode) {
            hotWordAdapter.setNewData(data);
        } else {
            wordAdapter.setNewData(data);
        }
    }

    private void refreshSearchHistoryWords() {
        historyWordGrid.post(new Runnable() {
            @Override
            public void run() {
                if (!aggregateSearchMode) return;
                ArrayList<String> history = Hawk.get(HawkConfig.SEARCH_HISTORY, new ArrayList<String>());
                historyWordGrid.removeAllViews();
                int itemHeight = getResources().getDimensionPixelSize(R.dimen.vs_50);
                int itemMargin = getResources().getDimensionPixelSize(R.dimen.vs_5);
                int paddingH = getResources().getDimensionPixelSize(R.dimen.vs_10);
                int minWidth = getResources().getDimensionPixelSize(R.dimen.vs_80);
                int availableWidth = historyWordGrid.getWidth();
                if (availableWidth <= 0) availableWidth = llHistoryWord.getWidth();
                float textSize = getResources().getDimension(R.dimen.ts_22);
                int textColor = getResources().getColor(R.color.color_FFFFFF);
                LinearLayout row = null;
                int rowWidth = 0;
                for (int i = 0; i < history.size(); i++) {
                    final String word = history.get(i);
                    TextView item = new TextView(SearchActivity.this);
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
                        historyWordGrid.addView(row, rowParams);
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
                }
            }
        });
    }

    /**
     * 拼音联想
     */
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
                            ArrayList hots = new ArrayList<>();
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
                                hots.add(keywordTxt.trim());
                            }
                            wordsSwitch.setText("猜你 想搜");
                            setHotWordsData(hots);
                            mGridViewWord.smoothScrollToPosition(0);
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

    private static ArrayList<String> hots;
    private static boolean hotWordsRequested;

    private void useDefaultHotWords() {
        ArrayList<String> data = new ArrayList<>();
        for (String word : DEFAULT_HOT_WORDS) {
            data.add(word);
        }
        cacheHotWords(data);
    }

    private void cacheHotWords(ArrayList<String> data) {
        hots = data;
        setHotWordsData(hots);
    }

    private String cleanHotWord(String title) {
        if (TextUtils.isEmpty(title)) return "";
        return title.trim().replaceAll("<|>|《|》|-", "").split(" ")[0];
    }

    private void addHotWord(ArrayList<String> data, String title) {
        String word = cleanHotWord(title);
        if (!TextUtils.isEmpty(word) && !data.contains(word)) {
            data.add(word);
        }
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
        if (aggregateSearchMode) {
            setAggregateHotTitle();
            refreshSearchHistoryWords();
        } else {
            setNormalWordTitle();
        }
        if (hots != null && !hots.isEmpty()) {
            setHotWordsData(hots);
            return;
        }
        if (hotWordsRequested) {
            return;
        }
        hotWordsRequested = true;
        // 加载热词
        OkGo.<String>get(HOT_SEARCH_URL)
                .headers("User-Agent", "Mozilla/5.0")
                .execute(new AbsCallback<String>() {
                    @Override
                    public void onSuccess(Response<String> response) {
                        try {
                            ArrayList<String> data = new ArrayList<String>();
                            JsonArray itemList = JsonParser.parseString(response.body()).getAsJsonObject().get("subjects").getAsJsonArray();
                            for (JsonElement ele : itemList) {
                                JsonObject obj = (JsonObject) ele;
                                if (obj.has("title")) {
                                    addHotWord(data, obj.get("title").getAsString());
                                }
                            }
                            if (data.isEmpty()) {
                                useDefaultHotWords();
                                return;
                            }
                            cacheHotWords(data);
                        } catch (Throwable th) {
                            th.printStackTrace();
                            useDefaultHotWords();
                        }
                    }

                    @Override
                    public void onError(Response<String> response) {
                        super.onError(response);
                        useDefaultHotWords();
                    }

                    @Override
                    public String convertResponse(okhttp3.Response response) throws Throwable {
                        return response.body().string();
                    }
                });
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
