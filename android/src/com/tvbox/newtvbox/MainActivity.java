package com.tvbox.newtvbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** new tvbox TV/手机双端主界面：自动+自定义精选、绑定失效诊断、交集筛选与严格搜索。 */
public class MainActivity extends Activity {
    private static final int REQ_IMPORT_CONFIG = 101;
    private static final int REQ_IMPORT_CATALOG = 102;

    private String configId = ConfigLoader.DEFAULT_CONFIG_ID;
    private List<Source> sources = new ArrayList<Source>();
    private List<MediaItem> catalog = new ArrayList<MediaItem>();
    private final Set<String> hidden = new HashSet<String>();
    private final Set<String> featured = new HashSet<String>();
    private final Set<String> autoFeatured = new HashSet<String>();
    private final Set<String> pendingAccount = new HashSet<String>();
    private final Set<String> manualHidden = new HashSet<String>();
    private final Set<String> userPinned = new HashSet<String>();
    private final Set<String> customFeatured = new HashSet<String>();
    private final Set<String> bound = new HashSet<String>();
    private final Set<String> selectedGenres = new HashSet<String>();
    private final Map<String, String> reasons = new HashMap<String, String>();
    private boolean autoFilter = true;
    private boolean autoFilterAccount = true;
    private int featuredLimit = 8;
    private boolean strict = true;
    private boolean showMore = false;
    private boolean showAccount = false;
    private boolean showBlocked = false;
    private boolean sidebarVisible = true;
    private double minRating = 0;
    private String mediaType = "movie";
    private String tab = "filter";
    private String query = "";

    private TextView statusText;
    private TextView summaryText;
    private TextView emptyHint;
    private TextView sidebarToggle;
    private LinearLayout sidebar;
    private LinearLayout sourceRows;
    private LinearLayout filterBar;
    private LinearLayout searchBar;
    private LinearLayout genreChipRow;
    private LinearLayout ratingChipRow;
    private Button btnMore;
    private Button btnAccount;
    private Button btnBlocked;
    private Button btnStrict;
    private EditText searchInput;
    private GridView grid;
    private LinearLayout tabRow;
    private LinearLayout settingsBox;
    private AlertDialog settingsDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        restoreState();
        String saved = Prefs.getConfigUrl(this);
        if (saved != null && saved.trim().length() > 0) {
            loadConfig(saved, false);
        } else {
            updateStatus();
            renderAll();
        }
    }

    // ---------------------------------------------------------------- UI 构建

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    private int color(int id) {
        return getResources().getColor(id);
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(size);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private Button button(String label, int size) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(size);
        b.setTextColor(color(R.color.text));
        b.setBackgroundResource(R.drawable.sel_item);
        b.setMinWidth(dp(48));
        b.setMinHeight(dp(34));
        b.setPadding(dp(8), dp(4), dp(8), dp(4));
        b.setAllCaps(false);
        return b;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(color(R.color.bg));
        setContentView(root);

        // 顶部栏
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(color(R.color.panel));
        header.setPadding(dp(14), dp(10), dp(14), dp(10));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        header.addView(text("new tvbox", 20, color(R.color.accent), true));
        statusText = text("加载配置中…", 12, color(R.color.muted), false);
        statusText.setSingleLine(true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, -2, 1f);
        sp.setMargins(dp(14), 0, dp(10), 0);
        header.addView(statusText, sp);

        Button btnConfig = button("配置地址", 13);
        btnConfig.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSettings(); }
        });
        header.addView(btnConfig);

        Button btnSettings = button("设置", 13);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.setMargins(dp(8), 0, 0, 0);
        btnSettings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSettings(); }
        });
        header.addView(btnSettings, bp);

        // 主 Tab
        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setBackgroundColor(color(R.color.bg));
        tabRow.setPadding(dp(12), dp(8), dp(12), dp(4));
        root.addView(tabRow, new LinearLayout.LayoutParams(-1, -2));

        addTab(tabRow, "电影筛选", "movie");
        addTab(tabRow, "电视筛选", "tv");
        addTab(tabRow, "搜索", "search");
        sidebarToggle = button("隐藏数据源", 12);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.setMargins(dp(8), 0, 0, 0);
        sidebarToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sidebarVisible = !sidebarVisible;
                sidebar.setVisibility(sidebarVisible ? View.VISIBLE : View.GONE);
                sidebarToggle.setText(sidebarVisible ? "隐藏数据源" : "显示数据源");
            }
        });
        tabRow.addView(sidebarToggle, tp);

        // 主体：左栏数据源 + 右侧内容
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(dp(10), dp(6), dp(10), dp(10));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackgroundColor(color(R.color.panel));
        sidebar.setPadding(dp(8), dp(8), dp(8), dp(8));
        int sideW = dp(getResources().getConfiguration().screenWidthDp >= 800 ? 256 : 178);
        LinearLayout.LayoutParams sideLp = new LinearLayout.LayoutParams(sideW, -1);
        sideLp.setMargins(0, 0, dp(10), 0);
        body.addView(sidebar, sideLp);

        ScrollView sideScroll = new ScrollView(this);
        sidebar.addView(sideScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        sourceRows = new LinearLayout(this);
        sourceRows.setOrientation(LinearLayout.VERTICAL);
        sideScroll.addView(sourceRows, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout sideActions = new LinearLayout(this);
        sideActions.setOrientation(LinearLayout.VERTICAL);
        sideActions.setPadding(0, dp(6), 0, 0);
        sidebar.addView(sideActions, new LinearLayout.LayoutParams(-1, -2));

        btnMore = button("展开更多 (0)", 11);
        btnMore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showMore = !showMore; renderSidebar(); }
        });
        sideActions.addView(btnMore, new LinearLayout.LayoutParams(-1, -2));

        btnAccount = button("展开需绑定/可能失效 (0)", 11);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.setMargins(0, dp(4), 0, 0);
        btnAccount.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showAccount = !showAccount; renderSidebar(); }
        });
        sideActions.addView(btnAccount, alp);

        btnBlocked = button("展开已屏蔽 (0)", 11);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.setMargins(0, dp(4), 0, 0);
        btnBlocked.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showBlocked = !showBlocked; renderSidebar(); }
        });
        sideActions.addView(btnBlocked, blp);

        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-1, -2);
        qlp.setMargins(0, dp(4), 0, 0);
        sideActions.addView(quick, qlp);

        Button onlyFeatured = button("仅精选", 11);
        onlyFeatured.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { resetToAuto(); }
        });
        quick.addView(onlyFeatured, new LinearLayout.LayoutParams(0, -2, 1f));

        Button showAll = button("全显示", 11);
        LinearLayout.LayoutParams salp = new LinearLayout.LayoutParams(0, -2, 1f);
        salp.setMargins(dp(4), 0, 0, 0);
        showAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                manualHidden.clear();
                autoFilter = false;
                autoFilterAccount = false;
                savePrefs();
                recoverClassify();
                renderAll();
            }
        });
        quick.addView(showAll, salp);

        // 右侧内容
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        body.addView(content, new LinearLayout.LayoutParams(0, -1, 1f));

        filterBar = new LinearLayout(this);
        filterBar.setOrientation(LinearLayout.VERTICAL);
        filterBar.setBackgroundColor(color(R.color.panel));
        filterBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        content.addView(filterBar, new LinearLayout.LayoutParams(-1, -2));

        filterBar.addView(text("类型（多选取交集）", 12, color(R.color.muted), true));
        genreChipRow = new LinearLayout(this);
        genreChipRow.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView genreScroll = new HorizontalScrollView(this);
        genreScroll.addView(genreChipRow);
        filterBar.addView(genreScroll, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout ratingTitle = new LinearLayout(this);
        ratingTitle.setPadding(0, dp(8), 0, 0);
        ratingTitle.addView(text("评分区间", 12, color(R.color.muted), true));
        filterBar.addView(ratingTitle, new LinearLayout.LayoutParams(-1, -2));
        ratingChipRow = new LinearLayout(this);
        ratingChipRow.setOrientation(LinearLayout.HORIZONTAL);
        filterBar.addView(ratingChipRow, new LinearLayout.LayoutParams(-1, -2));

        searchBar = new LinearLayout(this);
        searchBar.setOrientation(LinearLayout.VERTICAL);
        searchBar.setBackgroundColor(color(R.color.panel));
        searchBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        content.addView(searchBar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout searchLine = new LinearLayout(this);
        searchLine.setOrientation(LinearLayout.HORIZONTAL);
        searchLine.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.addView(searchLine, new LinearLayout.LayoutParams(-1, -2));

        searchInput = new EditText(this);
        searchInput.setHint("输入片名（严格模式：完全一致或严格子集）");
        searchInput.setTextColor(color(R.color.text));
        searchInput.setHintTextColor(color(R.color.muted));
        searchInput.setTextSize(15);
        searchInput.setSingleLine(true);
        searchLine.addView(searchInput, new LinearLayout.LayoutParams(0, -2, 1f));

        btnStrict = button("严格：开", 12);
        btnStrict.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                strict = !strict;
                Prefs.setStrict(MainActivity.this, strict);
                renderAll();
            }
        });
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(-2, -2);
        stlp.setMargins(dp(6), 0, dp(6), 0);
        searchLine.addView(btnStrict, stlp);

        Button btnSearch = button("搜索", 12);
        btnSearch.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { fetchFromVodApi(query); }
        });
        searchLine.addView(btnSearch);

        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s.toString();
                renderResults();
            }
            public void afterTextChanged(Editable s) {}
        });

        summaryText = text("", 13, color(R.color.accent), true);
        summaryText.setPadding(dp(12), dp(8), dp(12), dp(4));
        content.addView(summaryText, new LinearLayout.LayoutParams(-1, -2));

        emptyHint = text("空壳模式：本应用不内置任何配置文件、数据源或片库。\n"
                + "请点右上角「配置地址」，填入你自己的 TVBox 配置 JSON 地址，"
                + "或导入本地配置文件；也可在设置中填写标准 CMS 片库接口。",
                15, color(R.color.muted), false);
        emptyHint.setPadding(dp(20), dp(28), dp(20), dp(20));
        content.addView(emptyHint, new LinearLayout.LayoutParams(-1, 0, 1f));

        grid = new GridView(this);
        grid.setHorizontalSpacing(dp(10));
        grid.setVerticalSpacing(dp(10));
        grid.setPadding(dp(10), 0, dp(10), dp(10));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setNumColumns(getResources().getConfiguration().screenWidthDp >= 1000 ? 4 : 2);
        content.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));

        renderAll();
    }

    private void addTab(LinearLayout row, final String label, final String id) {
        Button b = button(label, 13);
        b.setTag("tab:" + id);
        b.setSelected(tab.equals(id));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, dp(8), 0);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                tab = id;
                if ("movie".equals(id) || "tv".equals(id)) {
                    mediaType = id;
                    Prefs.setMediaType(MainActivity.this, configId, id);
                }
                renderAll();
            }
        });
        row.addView(b, lp);
    }

    // ---------------------------------------------------------------- 状态与归类

    private void restoreState() {
        strict = Prefs.getStrict(this);
        mediaType = Prefs.getMediaType(this, configId);
        autoFilter = Prefs.getAutoFilter(this, configId);
        autoFilterAccount = Prefs.getAutoFilterAccount(this, configId);
        featuredLimit = Prefs.getFeaturedLimit(this, configId);
        minRating = Prefs.getMinRating(this, configId);
        selectedGenres.clear();
        selectedGenres.addAll(Prefs.getGenres(this, configId));
        hidden.clear();
        hidden.addAll(Prefs.getHidden(this, configId));
        manualHidden.clear();
        manualHidden.addAll(Prefs.getManualHidden(this, configId));
        userPinned.clear();
        userPinned.addAll(Prefs.getUserPinned(this, configId));
        customFeatured.clear();
        customFeatured.addAll(Prefs.getCustomFeatured(this, configId));
        bound.clear();
        bound.addAll(Prefs.getBound(this, configId));
        recoverClassify();
    }

    /** 根据自动规则 + 用户指定重算精选/屏蔽/需绑定分组。 */
    private void recoverClassify() {
        if (sources.isEmpty()) return;
        FilterEngine.ClassifyOptions o = new FilterEngine.ClassifyOptions();
        o.featuredLimit = featuredLimit;
        o.autoFilter = autoFilter;
        o.autoFilterAccount = autoFilterAccount;
        o.manualHidden = manualHidden;
        o.userPinned = userPinned;
        o.customKeywords = customFeatured;
        o.bound = bound;
        FilterEngine.ClassifyResult r = FilterEngine.classifySources(sources, o);
        hidden.clear();
        hidden.addAll(r.hidden);
        featured.clear();
        featured.addAll(r.featured);
        pendingAccount.clear();
        pendingAccount.addAll(r.pendingAccount);
        reasons.clear();
        reasons.putAll(r.reasons);
        autoFeatured.clear();
        for (String k : r.featured) {
            if (!r.pinned.contains(k)) autoFeatured.add(k);
        }
        savePrefs();
        updateStatus();
    }

    private void updateStatus() {
        if (configId == null || configId.trim().isEmpty()) {
            statusText.setText("空壳模式 · 未配置接口地址 · 点「配置地址」自行添加");
            return;
        }
        statusText.setText("配置：" + configId + " · " + sources.size() + " 源 · 精选 "
                + featured.size() + " · 需绑定 " + pendingAccount.size());
    }

    private void savePrefs() {
        Prefs.setHidden(this, configId, hidden);
        Prefs.setManualHidden(this, configId, manualHidden);
        Prefs.setUserPinned(this, configId, userPinned);
        Prefs.setCustomFeatured(this, configId, customFeatured);
        Prefs.setBound(this, configId, bound);
        Prefs.setAutoFilter(this, configId, autoFilter);
        Prefs.setAutoFilterAccount(this, configId, autoFilterAccount);
        Prefs.setFeaturedLimit(this, configId, featuredLimit);
        Prefs.setGenres(this, configId, selectedGenres);
        Prefs.setMinRating(this, configId, minRating);
        Prefs.setMediaType(this, configId, mediaType);
    }

    private void resetToAuto() {
        hidden.clear();
        featured.clear();
        manualHidden.clear();
        userPinned.clear();
        customFeatured.clear();
        bound.clear();
        autoFilter = true;
        autoFilterAccount = true;
        featuredLimit = 8;
        savePrefs();
        recoverClassify();
        renderAll();
        Toast.makeText(this, "已恢复自动精选与自动屏蔽", Toast.LENGTH_SHORT).show();
    }

    private void loadConfig(final String location, final boolean clearOldPrefs) {
        if (location == null || location.trim().length() == 0) {
            configId = ConfigLoader.DEFAULT_CONFIG_ID;
            sources = new ArrayList<Source>();
            catalog = new ArrayList<MediaItem>();
            hidden.clear();
            featured.clear();
            manualHidden.clear();
            userPinned.clear();
            customFeatured.clear();
            bound.clear();
            selectedGenres.clear();
            Prefs.setConfigUrl(this, ConfigLoader.DEFAULT_CONFIG_ID);
            updateStatus();
            renderAll();
            return;
        }
        status("正在加载配置…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    final List<Source> loaded = ConfigLoader.load(MainActivity.this, location);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            sources = loaded;
                            if (clearOldPrefs) {
                                hidden.clear();
                                featured.clear();
                                manualHidden.clear();
                                userPinned.clear();
                                customFeatured.clear();
                                bound.clear();
                                selectedGenres.clear();
                                autoFilter = true;
                                autoFilterAccount = true;
                                featuredLimit = 8;
                                minRating = 0;
                                Prefs.setConfigUrl(MainActivity.this, location);
                                savePrefs();
                            }
                            recoverClassify();
                            Catalog.mapItemsToSources(catalog, sources);
                            renderAll();
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            status("配置加载失败：" + e.getMessage());
                            Toast.makeText(MainActivity.this, "配置加载失败：" + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void fetchFromVodApi(final String keyword) {
        final String api = Prefs.getVodApiUrl(this);
        if (api == null || api.trim().isEmpty()) {
            renderResults();
            return;
        }
        status("正在请求片库接口…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    final List<MediaItem> items = keyword == null || keyword.trim().isEmpty()
                            ? VodApiClient.list(api, 1) : VodApiClient.search(api, keyword);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            Catalog.mapItemsToSources(items, sources);
                            catalog = items;
                            status("接口片库：" + items.size() + " 条 · " + api);
                            renderAll();
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            status("接口请求失败：" + e.getMessage());
                            renderResults();
                        }
                    });
                }
            }
        }).start();
    }

    private void status(String s) {
        statusText.setText(s);
    }

    // ---------------------------------------------------------------- 渲染

    private void renderAll() {
        renderTabs();
        renderSidebar();
        renderFilterBar();
        renderResults();
    }

    private void renderTabs() {
        for (int i = 0; i < tabRow.getChildCount(); i++) {
            View v = tabRow.getChildAt(i);
            Object tag = v.getTag();
            if (tag instanceof String && ((String) tag).startsWith("tab:")) {
                v.setSelected(((String) tag).substring(4).equals(tab));
            }
        }
        btnStrict.setText(strict ? "严格：开" : "严格：关");
        btnStrict.setSelected(strict);
    }

    private String focusTag() {
        View f = getCurrentFocus();
        return (f != null && f.getTag() instanceof String) ? (String) f.getTag() : null;
    }

    private void restoreFocus(ViewGroup parent, String tag) {
        if (tag == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View v = parent.getChildAt(i);
            if (tag.equals(v.getTag())) {
                v.requestFocus();
                return;
            }
            if (v instanceof ViewGroup) restoreFocus((ViewGroup) v, tag);
        }
    }

    private String sourceState(Source s) {
        if (hidden.contains(s.key)) return "blocked";
        if (featured.contains(s.key)) return "featured";
        return "more";
    }

    private void renderSidebar() {
        String keepFocus = focusTag();
        sourceRows.removeAllViews();
        List<Source> feat = new ArrayList<Source>();
        List<Source> more = new ArrayList<Source>();
        List<Source> blocked = new ArrayList<Source>();
        List<Source> account = new ArrayList<Source>();
        for (Source s : sources) {
            String st = sourceState(s);
            if ("featured".equals(st)) feat.add(s);
            else if (pendingAccount.contains(s.key)) account.add(s);
            else if ("blocked".equals(st)) blocked.add(s);
            else more.add(s);
        }
        sourceRows.addView(groupLabel("常用精选 (" + feat.size() + ")★用户/☆自动"));
        for (Source s : feat) sourceRows.addView(sourceRow(s, false));
        if (showMore) {
            sourceRows.addView(groupLabel("更多数据源 (" + more.size() + ")"));
            for (Source s : more) sourceRows.addView(sourceRow(s, false));
        }
        if (showAccount) {
            sourceRows.addView(groupLabel("需绑定/可能失效 (" + account.size() + ")"));
            for (Source s : account) sourceRows.addView(sourceRow(s, true));
        }
        if (showBlocked) {
            sourceRows.addView(groupLabel("已屏蔽/失效 (" + blocked.size() + ")"));
            for (Source s : blocked) sourceRows.addView(sourceRow(s, false));
        }
        btnMore.setText((showMore ? "收起" : "展开") + "更多 (" + more.size() + ")");
        btnAccount.setText((showAccount ? "收起" : "展开") + "需绑定/失效 (" + account.size() + ")");
        btnBlocked.setText((showBlocked ? "收起" : "展开") + "已屏蔽 (" + blocked.size() + ")");
        restoreFocus(sourceRows, keepFocus);
    }

    private TextView groupLabel(String label) {
        TextView tv = text(label, 11, color(R.color.muted), true);
        tv.setPadding(dp(6), dp(10), dp(6), dp(4));
        return tv;
    }

    /** 左栏单行：点整行切换显隐；★ 指定/取消精选；「绑」标记已绑定账号。 */
    private LinearLayout sourceRow(final Source s, boolean bindButton) {
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.sel_item);
        row.setFocusable(true);
        row.setClickable(true);
        row.setTag("row:" + s.key);
        row.setPadding(dp(5), dp(3), dp(3), dp(3));

        String suffix = "";
        if (pendingAccount.contains(s.key)) suffix = " · " + reasons.get(s.key);
        else if (hidden.contains(s.key) && reasons.containsKey(s.key)) suffix = " · " + reasons.get(s.key);
        TextView name = text(s.label() + suffix, 11,
                hidden.contains(s.key) ? color(R.color.muted) : color(R.color.text), false);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

        boolean isPinned = userPinned.contains(s.key) || FilterEngine.matchesCustomKeyword(s, customFeatured);
        final Button star = button(isPinned ? "★" : (featured.contains(s.key) ? "☆" : "·"), 12);
        star.setTag("star:" + s.key);
        star.setMinWidth(dp(22));
        star.setPadding(dp(1), dp(1), dp(1), dp(1));
        star.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (userPinned.contains(s.key) || FilterEngine.matchesCustomKeyword(s, customFeatured)) {
                    userPinned.remove(s.key);
                    for (String kw : new ArrayList<String>(customFeatured)) {
                        if (s.name.contains(kw) || s.key.contains(kw)) customFeatured.remove(kw);
                    }
                } else {
                    userPinned.add(s.key);
                    manualHidden.remove(s.key);
                    bound.add(s.key);
                }
                recoverClassify();
                renderAll();
            }
        });
        row.addView(star);

        if (bindButton) {
            Button bind = button(bound.contains(s.key) ? "已绑" : "绑定", 10);
            bind.setTag("bind:" + s.key);
            bind.setMinWidth(dp(34));
            bind.setPadding(dp(2), dp(1), dp(2), dp(1));
            bind.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (bound.contains(s.key)) bound.remove(s.key);
                    else {
                        bound.add(s.key);
                        manualHidden.remove(s.key);
                    }
                    recoverClassify();
                    renderAll();
                }
            });
            row.addView(bind);
        }

        Button eye = button(hidden.contains(s.key) ? "隐" : "显", 10);
        eye.setTag("eye:" + s.key);
        eye.setMinWidth(dp(22));
        eye.setPadding(dp(1), dp(1), dp(1), dp(1));
        row.addView(eye);

        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleSource(s); }
        });
        return row;
    }

    private void toggleSource(Source s) {
        if (hidden.contains(s.key)) {
            hidden.remove(s.key);
            manualHidden.remove(s.key);
            if (FilterEngine.isAccountRequiredSource(s)) bound.add(s.key);
        } else {
            hidden.add(s.key);
            featured.remove(s.key);
            userPinned.remove(s.key);
            manualHidden.add(s.key);
        }
        recoverClassify();
        renderAll();
    }

    private void renderFilterBar() {
        String keepFocus = focusTag();
        boolean isSearch = "search".equals(tab);
        filterBar.setVisibility(isSearch ? View.GONE : View.VISIBLE);
        searchBar.setVisibility(isSearch ? View.VISIBLE : View.GONE);
        if (isSearch) return;

        genreChipRow.removeAllViews();
        List<String> genres = Catalog.collectGenres(catalog, mediaType);
        for (String g : genres) {
            final String genre = g;
            boolean on = selectedGenres.contains(g);
            TextView chip = text(genre, 12, on ? Color.parseColor("#1A202E") : color(R.color.text), on);
            chip.setBackgroundResource(R.drawable.sel_chip);
            chip.setSelected(on);
            chip.setPadding(dp(12), dp(5), dp(12), dp(5));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setTag("genre:" + genre);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (selectedGenres.contains(genre)) selectedGenres.remove(genre);
                    else selectedGenres.add(genre);
                    savePrefs();
                    renderFilterBar();
                    renderResults();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, dp(6), 0);
            genreChipRow.addView(chip, lp);
        }

        ratingChipRow.removeAllViews();
        for (int i = 0; i < FilterEngine.RATING_OPTIONS.length; i++) {
            final double floor = FilterEngine.RATING_OPTIONS[i];
            final String label = floor == 0 ? "全部" : ((int) floor) + "+";
            boolean on = minRating == floor;
            TextView chip = text(label, 12, on ? Color.parseColor("#1A202E") : color(R.color.text), on);
            chip.setBackgroundResource(R.drawable.sel_chip);
            chip.setSelected(on);
            chip.setPadding(dp(14), dp(5), dp(14), dp(5));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setTag("rating:" + (int) floor);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    minRating = floor;
                    savePrefs();
                    renderFilterBar();
                    renderResults();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, dp(6), 0);
            ratingChipRow.addView(chip, lp);
        }
        restoreFocus(filterBar, keepFocus);
    }

    private void renderResults() {
        boolean noCatalog = catalog.isEmpty();
        if (noCatalog) {
            emptyHint.setText(sources.isEmpty()
                    ? "空壳模式：本应用不内置任何配置文件、数据源或片库。\n"
                      + "请点右上角「配置地址」，填入你自己的 TVBox 配置 JSON 地址，"
                      + "或导入本地配置文件；也可在设置中填写标准 CMS 片库接口。"
                    : "已加载 " + sources.size() + " 个数据源，尚未获取片单。\n"
                      + "请在设置中填写你自己的片库接口地址（标准 CMS JSON API）或导入片库 JSON；"
                      + "类型交集筛选、评分筛选、数据源定制与严格搜索已生效。");
            emptyHint.setVisibility(View.VISIBLE);
            grid.setVisibility(View.GONE);
        } else {
            emptyHint.setVisibility(View.GONE);
            grid.setVisibility(View.VISIBLE);
        }
        FilterEngine.FilterOptions opts = new FilterEngine.FilterOptions();
        opts.hiddenSources = hidden;
        opts.query = "search".equals(tab) ? query : "";
        opts.strict = strict;
        opts.mediaType = "search".equals(tab) ? "" : mediaType;
        opts.genres = new ArrayList<String>(selectedGenres);
        opts.minRating = "search".equals(tab) ? 0 : minRating;
        List<MediaItem> items = FilterEngine.filterItems(catalog, opts);

        StringBuilder sb = new StringBuilder();
        if ("search".equals(tab)) {
            sb.append(strict ? "严格模式" : "模糊模式").append(" · 关键词「").append(query).append("」");
        } else {
            if (!selectedGenres.isEmpty()) {
                List<String> sorted = new ArrayList<String>(selectedGenres);
                Collections.sort(sorted);
                sb.append(android.text.TextUtils.join(" ∩ ", sorted));
            } else sb.append("全部类型");
            if (minRating > 0) sb.append(" · ").append((int) minRating).append("+");
        }
        sb.append(" · 命中 ").append(items.size()).append(" / ").append(catalog.size())
          .append(" · 屏蔽源 ").append(hidden.size());
        summaryText.setText(sb.toString());
        grid.setAdapter(new CardAdapter(items));
    }

    /** 卡片网格适配器：TV 焦点高亮 + 手机点击查看详情。 */
    private class CardAdapter extends BaseAdapter {
        private final List<MediaItem> items;
        CardAdapter(List<MediaItem> items) { this.items = items; }
        public int getCount() { return items.size(); }
        public Object getItem(int p) { return items.get(p); }
        public long getItemId(int p) { return p; }

        public View getView(int p, View reuse, ViewGroup parent) {
            final MediaItem it = items.get(p);
            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.sel_item);
            card.setFocusable(true);
            card.setClickable(true);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));

            TextView title = text(it.title, 16, color(R.color.text), true);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(title);

            String genreText = it.genres.isEmpty() ? "未分类" : android.text.TextUtils.join(" / ", it.genres);
            String info = (it.year.isEmpty() ? "" : it.year + " · ")
                    + (it.rating > 0 ? "评分 " + it.rating + " · " : "") + genreText;
            TextView sub = text(info, 11, color(R.color.accent), false);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sub.setPadding(0, dp(4), 0, 0);
            card.addView(sub);

            TextView src = text("源：" + (it.sourceName.isEmpty() ? it.sourceKey : it.sourceName),
                    11, color(R.color.muted), false);
            src.setSingleLine(true);
            src.setEllipsize(android.text.TextUtils.TruncateAt.END);
            src.setPadding(0, dp(4), 0, 0);
            card.addView(src);

            card.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    String msg = it.title + "\n类型：" +
                            (it.genres.isEmpty() ? "未分类" : android.text.TextUtils.join(" / ", it.genres))
                            + "\n评分：" + (it.rating > 0 ? it.rating : "暂无")
                            + "\n来源：" + (it.sourceName.isEmpty() ? it.sourceKey : it.sourceName)
                            + "\n\n播放需对应 spider 插件支持，本端提供筛选与数据源定制。";
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle(it.title).setMessage(msg)
                            .setPositiveButton("确定", null).show();
                }
            });
            return card;
        }
    }

    // ---------------------------------------------------------------- 设置面板

    private void showSettings() {
        final ScrollView scroll = new ScrollView(this);
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(16));
        settingsBox = box;
        scroll.addView(box);

        // 1) 配置地址（空壳：不内置任何配置，完全由用户提供）
        box.addView(text("接口配置地址", 15, color(R.color.accent), true));
        box.addView(text("本应用为空壳，不内置任何配置或片源；请填入你自己的 TVBox 配置 JSON 地址，或导入本地配置文件。",
                11, color(R.color.muted), false));
        final EditText cfgInput = new EditText(this);
        cfgInput.setHint("https://你的配置地址/config.json");
        cfgInput.setHintTextColor(color(R.color.muted));
        cfgInput.setText(Prefs.getConfigUrl(this));
        cfgInput.setTextColor(color(R.color.text));
        cfgInput.setTextSize(13);
        cfgInput.setSingleLine(true);
        box.addView(cfgInput);

        LinearLayout cfgBtns = new LinearLayout(this);
        cfgBtns.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(cfgBtns);

        Button loadCfg = button("加载地址", 12);
        cfgBtns.addView(loadCfg, new LinearLayout.LayoutParams(0, -2, 1f));
        loadCfg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String url = cfgInput.getText().toString().trim();
                configId = url;
                restoreState();
                loadConfig(url, true);
                if (settingsDialog != null) settingsDialog.dismiss();
                if (url.isEmpty()) Toast.makeText(MainActivity.this, "地址为空，已回到空壳模式", Toast.LENGTH_SHORT).show();
            }
        });

        Button clearCfg = button("清空配置", 12);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, -2, 1f);
        fp.setMargins(dp(6), 0, 0, 0);
        cfgBtns.addView(clearCfg, fp);
        clearCfg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                cfgInput.setText("");
                configId = ConfigLoader.DEFAULT_CONFIG_ID;
                restoreState();
                loadConfig(ConfigLoader.DEFAULT_CONFIG_ID, true);
                if (settingsDialog != null) settingsDialog.dismiss();
                Toast.makeText(MainActivity.this, "已清空配置，回到空壳模式", Toast.LENGTH_SHORT).show();
            }
        });

        Button importCfg = button("导入本地", 12);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, -2, 1f);
        ip.setMargins(dp(6), 0, 0, 0);
        cfgBtns.addView(importCfg, ip);
        importCfg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("application/json");
                startActivityForResult(Intent.createChooser(i, "选择配置文件"), REQ_IMPORT_CONFIG);
            }
        });

        // 2) 自定义精选（用户指定优先于自动推荐）
        box.addView(text("自定义精选（用户指定，优先于自动）", 15, color(R.color.accent), true));
        box.addView(text("输入你配置中的源名称或 key，逗号/空格/换行分隔，例如：常用源A,常用源B", 11, color(R.color.muted), false));
        final EditText customInput = new EditText(this);
        customInput.setHint("留空则完全使用自动推荐");
        customInput.setText(android.text.TextUtils.join(", ", customFeatured));
        customInput.setTextColor(color(R.color.text));
        customInput.setHintTextColor(color(R.color.muted));
        customInput.setTextSize(13);
        box.addView(customInput);

        LinearLayout pinBtns = new LinearLayout(this);
        pinBtns.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(pinBtns);

        Button savePin = button("保存精选名单", 12);
        pinBtns.addView(savePin, new LinearLayout.LayoutParams(0, -2, 1f));
        savePin.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                customFeatured.clear();
                String raw = customInput.getText().toString();
                for (String kw : raw.split("[,，;；\\s\\n]+")) {
                    String k = kw.trim();
                    if (k.length() > 0) customFeatured.add(k);
                }
                recoverClassify();
                renderAll();
                buildSourceStates(box);
                Toast.makeText(MainActivity.this, "已应用自定义精选：" + customFeatured.size() + " 个关键词",
                        Toast.LENGTH_SHORT).show();
            }
        });

        final Button limitBtn = button("精选数量：" + featuredLimit, 12);
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(0, -2, 1f);
        lbp.setMargins(dp(6), 0, 0, 0);
        pinBtns.addView(limitBtn, lbp);
        limitBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                featuredLimit = featuredLimit >= 12 ? 4 : featuredLimit + 2;
                limitBtn.setText("精选数量：" + featuredLimit);
                recoverClassify();
                renderAll();
            }
        });

        Button resetBtn = button("恢复自动", 12);
        LinearLayout.LayoutParams rbp = new LinearLayout.LayoutParams(0, -2, 1f);
        rbp.setMargins(dp(6), 0, 0, 0);
        pinBtns.addView(resetBtn, rbp);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                resetToAuto();
                customInput.setText("");
                limitBtn.setText("精选数量：8");
                buildSourceStates(box);
            }
        });

        // 3) 片库接口地址
        box.addView(text("片库接口地址（可选，标准 CMS JSON API）", 14, color(R.color.accent), true));
        final EditText apiInput = new EditText(this);
        apiInput.setHint("https://example.com/api.php/provide/vod/");
        apiInput.setText(Prefs.getVodApiUrl(this));
        apiInput.setTextColor(color(R.color.text));
        apiInput.setHintTextColor(color(R.color.muted));
        apiInput.setTextSize(13);
        apiInput.setSingleLine(true);
        box.addView(apiInput);

        LinearLayout apiBtns = new LinearLayout(this);
        apiBtns.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(apiBtns);
        Button saveApi = button("保存并拉取", 12);
        apiBtns.addView(saveApi, new LinearLayout.LayoutParams(0, -2, 1f));
        saveApi.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Prefs.setVodApiUrl(MainActivity.this, apiInput.getText().toString().trim());
                fetchFromVodApi("");
                if (settingsDialog != null) settingsDialog.dismiss();
            }
        });
        Button importCatalog = button("导入片库JSON", 12);
        LinearLayout.LayoutParams icp = new LinearLayout.LayoutParams(0, -2, 1f);
        icp.setMargins(dp(6), 0, 0, 0);
        apiBtns.addView(importCatalog, icp);
        importCatalog.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("application/json");
                startActivityForResult(Intent.createChooser(i, "选择片库文件"), REQ_IMPORT_CATALOG);
            }
        });

        // 4) 自动判断开关
        final CheckBox autoCb = new CheckBox(this);
        autoCb.setText("自动屏蔽无意义/非点播源");
        autoCb.setTextColor(color(R.color.text));
        autoCb.setChecked(autoFilter);
        autoCb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                autoFilter = checked;
                recoverClassify();
                renderAll();
                buildSourceStates(box);
            }
        });
        box.addView(autoCb);

        final CheckBox accountCb = new CheckBox(this);
        accountCb.setText("自动识别需绑定账号的网盘源（可能失效）");
        accountCb.setTextColor(color(R.color.text));
        accountCb.setChecked(autoFilterAccount);
        accountCb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                autoFilterAccount = checked;
                recoverClassify();
                renderAll();
                buildSourceStates(box);
            }
        });
        box.addView(accountCb);

        final CheckBox strictCb = new CheckBox(this);
        strictCb.setText("搜索片名严格模式（完全一致或严格子集）");
        strictCb.setTextColor(color(R.color.text));
        strictCb.setChecked(strict);
        strictCb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                strict = checked;
                Prefs.setStrict(MainActivity.this, strict);
                renderAll();
            }
        });
        box.addView(strictCb);

        box.addView(text("左栏数据源显示定制（常用 / 显示 / 屏蔽 / 已绑定）", 14, color(R.color.accent), true));
        box.addView(text("与左栏开关双向同步；「已绑定」用于解除网盘源的失效判定", 11, color(R.color.muted), false));
        buildSourceStates(box);

        settingsDialog = new AlertDialog.Builder(this)
                .setTitle("设置与数据源定制")
                .setView(scroll)
                .setPositiveButton("完成", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) { renderAll(); }
                })
                .create();
        settingsDialog.show();
    }

    /** 设置面板中的四态数据源清单。 */
    private void buildSourceStates(final LinearLayout box) {
        for (int i = box.getChildCount() - 1; i >= 0; i--) {
            View v = box.getChildAt(i);
            if ("source-states".equals(v.getTag())) box.removeViewAt(i);
        }
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("source-states");
        for (final Source s : sources) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(3), 0, dp(3));
            FilterEngine.Diagnosis d = FilterEngine.diagnose(s);
            String prefix = featured.contains(s.key)
                    ? (userPinned.contains(s.key) || FilterEngine.matchesCustomKeyword(s, customFeatured) ? "★ " : "☆ ")
                    : (hidden.contains(s.key) ? "✕ " : "· ");
            String diag = d.accountRequired
                    ? (bound.contains(s.key) ? "[已绑定]" : "[需绑定]")
                    : (d.lowValue ? "[非点播]" : "");
            TextView label = text(prefix + s.label() + " " + diag, 11,
                    hidden.contains(s.key) ? color(R.color.muted) : color(R.color.text), false);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));

            row.addView(stateButton(s, "常用", "featured"));
            row.addView(stateButton(s, "显示", "more"));
            row.addView(stateButton(s, "屏蔽", "blocked"));
            row.addView(stateButton(s, "已绑定", "bound"));
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        box.addView(list);
    }

    private Button stateButton(final Source s, String label, final String target) {
        final Button b = button(label, 9);
        b.setMinWidth(dp(38));
        b.setPadding(dp(3), dp(3), dp(3), dp(3));
        b.setSelected(target.equals(sourceState(s))
                || ("bound".equals(target) && bound.contains(s.key)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(2), 0, 0, 0);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if ("featured".equals(target)) {
                    userPinned.add(s.key);
                    manualHidden.remove(s.key);
                    bound.add(s.key);
                } else if ("blocked".equals(target)) {
                    manualHidden.add(s.key);
                    userPinned.remove(s.key);
                } else if ("bound".equals(target)) {
                    if (bound.contains(s.key)) bound.remove(s.key);
                    else {
                        bound.add(s.key);
                        manualHidden.remove(s.key);
                    }
                } else {
                    manualHidden.remove(s.key);
                    userPinned.remove(s.key);
                    if (FilterEngine.isAccountRequiredSource(s)) bound.add(s.key);
                }
                recoverClassify();
                renderAll();
                if (settingsBox != null) buildSourceStates(settingsBox);
            }
        });
        return b;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final boolean isConfig = requestCode == REQ_IMPORT_CONFIG;
        new Thread(new Runnable() {
            public void run() {
                try {
                    String json = Catalog.readStream(getContentResolver().openInputStream(uri));
                    if (isConfig) {
                        final List<Source> list = ConfigLoader.parseSites(json);
                        runOnUiThread(new Runnable() {
                            public void run() {
                                sources = list;
                                configId = uri.toString();
                                hidden.clear();
                                featured.clear();
                                manualHidden.clear();
                                userPinned.clear();
                                customFeatured.clear();
                                bound.clear();
                                Prefs.setConfigUrl(MainActivity.this, configId);
                                recoverClassify();
                                Catalog.mapItemsToSources(catalog, sources);
                                savePrefs();
                                updateStatus();
                                renderAll();
                            }
                        });
                    } else {
                        final List<MediaItem> items = Catalog.parse(json);
                        runOnUiThread(new Runnable() {
                            public void run() {
                                catalog = items;
                                Catalog.mapItemsToSources(catalog, sources);
                                status("已导入片库：" + items.size() + " 条");
                                renderAll();
                            }
                        });
                    }
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            Toast.makeText(MainActivity.this, "导入失败：" + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }
}
