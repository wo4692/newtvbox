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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** new tvbox TV/手机双端主界面：精选数据源、交集筛选、评分下限与严格搜索。 */
public class MainActivity extends Activity {
    private static final int REQ_IMPORT_CONFIG = 101;
    private static final int REQ_IMPORT_CATALOG = 102;

    private String configId = ConfigLoader.DEFAULT_CONFIG_ID;
    private List<Source> sources = new ArrayList<Source>();
    private List<MediaItem> catalog = new ArrayList<MediaItem>();
    private final Set<String> hidden = new HashSet<String>();
    private final Set<String> featured = new HashSet<String>();
    private final Set<String> manualHidden = new HashSet<String>();
    private final Set<String> selectedGenres = new HashSet<String>();
    private boolean autoFilter = true;
    private boolean strict = true;
    private boolean showMore = false;
    private boolean showBlocked = false;
    private boolean sidebarVisible = true;
    private double minRating = 0;
    private String mediaType = "movie";
    private String tab = "filter";
    private String query = "";

    private TextView statusText;
    private TextView summaryText;
    private TextView sidebarToggle;
    private LinearLayout sidebar;
    private LinearLayout sourceRows;
    private LinearLayout filterBar;
    private LinearLayout searchBar;
    private LinearLayout genreChipRow;
    private LinearLayout ratingChipRow;
    private Button btnMore;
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
        loadDemoCatalog();
        loadConfig(Prefs.getConfigUrl(this), false);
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
        b.setMinWidth(dp(56));
        b.setMinHeight(dp(36));
        b.setPadding(dp(10), dp(5), dp(10), dp(5));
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

        TextView brand = text("new tvbox", 20, color(R.color.accent), true);
        header.addView(brand);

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
        int sideW = dp(getResources().getConfiguration().screenWidthDp >= 800 ? 248 : 178);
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

        btnMore = button("展开更多 (0)", 12);
        btnMore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showMore = !showMore; renderSidebar(); }
        });
        sideActions.addView(btnMore, new LinearLayout.LayoutParams(-1, -2));

        btnBlocked = button("展开已屏蔽 (0)", 12);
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
            public void onClick(View v) {
                manualHidden.clear();
                hidden.clear();
                autoFilter = true;
                FilterEngine.ClassifyResult r = FilterEngine.classifySources(sources, 8, true);
                hidden.addAll(r.hidden);
                featured.clear();
                featured.addAll(r.featured);
                savePrefs();
                renderAll();
            }
        });
        quick.addView(onlyFeatured, new LinearLayout.LayoutParams(0, -2, 1f));

        Button showAll = button("全显示", 11);
        LinearLayout.LayoutParams salp = new LinearLayout.LayoutParams(0, -2, 1f);
        salp.setMargins(dp(4), 0, 0, 0);
        showAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hidden.clear();
                manualHidden.clear();
                autoFilter = false;
                savePrefs();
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

        LinearLayout quickWords = new LinearLayout(this);
        quickWords.setOrientation(LinearLayout.HORIZONTAL);
        quickWords.setPadding(0, dp(6), 0, 0);
        String[] words = {"梦响年代", "梦响年代 全22集", "星际穿越", "盗梦空间"};
        for (int i = 0; i < words.length; i++) {
            final String w = words[i];
            TextView chip = text(w, 12, color(R.color.accent), false);
            chip.setBackgroundResource(R.drawable.sel_chip);
            chip.setPadding(dp(10), dp(4), dp(10), dp(4));
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { searchInput.setText(w); }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.setMargins(0, 0, dp(6), 0);
            quickWords.addView(chip, clp);
        }
        searchBar.addView(quickWords, new LinearLayout.LayoutParams(-1, -2));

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

    // ---------------------------------------------------------------- 状态与加载

    private void restoreState() {
        strict = Prefs.getStrict(this);
        mediaType = Prefs.getMediaType(this, configId);
        autoFilter = Prefs.getAutoFilter(this, configId);
        minRating = Prefs.getMinRating(this, configId);
        selectedGenres.clear();
        selectedGenres.addAll(Prefs.getGenres(this, configId));
        hidden.clear();
        hidden.addAll(Prefs.getHidden(this, configId));
        manualHidden.clear();
        manualHidden.addAll(Prefs.getSet(getSharedPreferences("ntb_manual", MODE_PRIVATE), "keys"));
        featured.clear();
        featured.addAll(Prefs.getFeatured(this, configId));
    }

    private void savePrefs() {
        Prefs.setHidden(this, configId, hidden);
        Prefs.setFeatured(this, configId, featured);
        Prefs.setAutoFilter(this, configId, autoFilter);
        Prefs.setGenres(this, configId, selectedGenres);
        Prefs.setMinRating(this, configId, minRating);
        Prefs.setMediaType(this, configId, mediaType);
        Prefs.putSet(getSharedPreferences("ntb_manual", MODE_PRIVATE), "keys", manualHidden);
    }

    private void loadDemoCatalog() {
        try {
            String json = Catalog.readStream(getAssets().open("demo-catalog.json"));
            catalog = Catalog.parse(json);
        } catch (Exception e) {
            status("内置片库读取失败：" + e.getMessage());
        }
    }

    private void loadConfig(final String location, final boolean clearOldPrefs) {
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
                                selectedGenres.clear();
                                minRating = 0;
                                autoFilter = true;
                                FilterEngine.ClassifyResult r =
                                        FilterEngine.classifySources(sources, 8, true);
                                hidden.addAll(r.hidden);
                                featured.addAll(r.featured);
                                Prefs.setConfigUrl(MainActivity.this, location);
                                savePrefs();
                            }
                            Catalog.mapItemsToSources(catalog, sources);
                            String name = location.equals(ConfigLoader.DEFAULT_CONFIG_ID)
                                    ? "内置饭太硬 fty.json" : location;
                            status("配置：" + name + " · " + sources.size() + " 个源");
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

    private String sourceState(Source s) {
        if (hidden.contains(s.key)) return "blocked";
        if (featured.contains(s.key)) return "featured";
        return "more";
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

    private void renderSidebar() {
        String keepFocus = focusTag();
        sourceRows.removeAllViews();
        List<Source> feat = new ArrayList<Source>();
        List<Source> more = new ArrayList<Source>();
        List<Source> blocked = new ArrayList<Source>();
        for (Source s : sources) {
            String st = sourceState(s);
            if ("featured".equals(st)) feat.add(s);
            else if ("blocked".equals(st)) blocked.add(s);
            else more.add(s);
        }
        sourceRows.addView(groupLabel("常用精选 (" + feat.size() + ")"));
        for (Source s : feat) sourceRows.addView(sourceRow(s));
        if (showMore) {
            sourceRows.addView(groupLabel("更多数据源 (" + more.size() + ")"));
            for (Source s : more) sourceRows.addView(sourceRow(s));
        }
        if (showBlocked) {
            sourceRows.addView(groupLabel("已屏蔽/失效 (" + blocked.size() + ")"));
            for (Source s : blocked) sourceRows.addView(sourceRow(s));
        }
        btnMore.setText((showMore ? "收起" : "展开") + "更多 (" + more.size() + ")");
        btnBlocked.setText((showBlocked ? "收起" : "展开") + "已屏蔽 (" + blocked.size() + ")");
        restoreFocus(sourceRows, keepFocus);
    }

    private TextView groupLabel(String label) {
        TextView tv = text(label, 11, color(R.color.muted), true);
        tv.setPadding(dp(6), dp(10), dp(6), dp(4));
        return tv;
    }

    /** 左栏单行：点击整行切换显示/屏蔽；★ 切换精选。 */
    private LinearLayout sourceRow(final Source s) {
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.sel_item);
        row.setFocusable(true);
        row.setClickable(true);
        row.setTag("row:" + s.key);
        row.setPadding(dp(6), dp(4), dp(4), dp(4));

        TextView name = text(s.label(), 12,
                hidden.contains(s.key) ? color(R.color.muted) : color(R.color.text), false);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

        final Button star = button(featured.contains(s.key) ? "★" : "☆", 12);
        star.setTag("star:" + s.key);
        star.setMinWidth(dp(26));
        star.setPadding(dp(2), dp(2), dp(2), dp(2));
        star.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (featured.contains(s.key)) featured.remove(s.key);
                else {
                    featured.add(s.key);
                    hidden.remove(s.key);
                    manualHidden.remove(s.key);
                }
                savePrefs();
                renderAll();
            }
        });
        row.addView(star);

        Button eye = button(hidden.contains(s.key) ? "隐" : "显", 11);
        eye.setTag("eye:" + s.key);
        eye.setMinWidth(dp(26));
        eye.setPadding(dp(2), dp(2), dp(2), dp(2));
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
        } else {
            hidden.add(s.key);
            featured.remove(s.key);
            manualHidden.add(s.key);
        }
        savePrefs();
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
            TextView chip = text(genre, 12,
                    selectedGenres.contains(g) ? Color.parseColor("#1A202E") : color(R.color.text),
                    selectedGenres.contains(g));
            chip.setBackgroundResource(R.drawable.sel_chip);
            chip.setSelected(selectedGenres.contains(g));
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
            TextView chip = text(label, 12,
                    minRating == floor ? Color.parseColor("#1A202E") : color(R.color.text),
                    minRating == floor);
            chip.setBackgroundResource(R.drawable.sel_chip);
            chip.setSelected(minRating == floor);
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
          .append(" · 已屏蔽源 ").append(hidden.size());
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

        box.addView(text("接口配置地址", 15, color(R.color.accent), true));
        box.addView(text("填入 TVBox 配置 JSON 地址，例如饭太硬 fty.json", 11, color(R.color.muted), false));
        final EditText cfgInput = new EditText(this);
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
                if (url.isEmpty()) url = ConfigLoader.DEFAULT_CONFIG_ID;
                configId = url;
                restoreState();
                loadConfig(url, true);
                if (settingsDialog != null) settingsDialog.dismiss();
            }
        });

        Button fty = button("饭太硬", 12);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, -2, 1f);
        fp.setMargins(dp(6), 0, 0, 0);
        cfgBtns.addView(fty, fp);
        fty.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                cfgInput.setText(ConfigLoader.DEFAULT_CONFIG_ID);
                configId = ConfigLoader.DEFAULT_CONFIG_ID;
                restoreState();
                loadConfig(ConfigLoader.DEFAULT_CONFIG_ID, true);
                if (settingsDialog != null) settingsDialog.dismiss();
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

        final CheckBox autoCb = new CheckBox(this);
        autoCb.setText("自动屏蔽无意义/非点播数据源");
        autoCb.setTextColor(color(R.color.text));
        autoCb.setChecked(autoFilter);
        autoCb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                autoFilter = checked;
                hidden.clear();
                if (checked) {
                    for (Source s : sources) {
                        if (FilterEngine.isLowValueSource(s)) hidden.add(s.key);
                    }
                }
                hidden.addAll(manualHidden);
                savePrefs();
                renderAll();
                buildSourceStates(box);
            }
        });
        box.addView(autoCb);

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

        box.addView(text("左栏数据源显示定制（常用 / 显示 / 屏蔽）", 14, color(R.color.accent), true));
        box.addView(text("与左栏开关双向同步，按配置地址分别保存", 11, color(R.color.muted), false));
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

    /** 设置面板中的三态数据源清单。 */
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
            TextView label = text((featured.contains(s.key) ? "★ " :
                    (hidden.contains(s.key) ? "✕ " : "· ")) + s.label(),
                    12, hidden.contains(s.key) ? color(R.color.muted) : color(R.color.text), false);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));

            row.addView(stateButton(s, "常用", "featured"));
            row.addView(stateButton(s, "显示", "more"));
            row.addView(stateButton(s, "屏蔽", "blocked"));
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        box.addView(list);
    }

    private Button stateButton(final Source s, String label, final String target) {
        final Button b = button(label, 10);
        b.setMinWidth(dp(44));
        b.setSelected(target.equals(sourceState(s)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(3), 0, 0, 0);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if ("featured".equals(target)) {
                    featured.add(s.key);
                    hidden.remove(s.key);
                    manualHidden.remove(s.key);
                } else if ("blocked".equals(target)) {
                    hidden.add(s.key);
                    featured.remove(s.key);
                    manualHidden.add(s.key);
                } else {
                    hidden.remove(s.key);
                    featured.remove(s.key);
                    manualHidden.remove(s.key);
                }
                savePrefs();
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
                                hidden.clear();
                                featured.clear();
                                manualHidden.clear();
                                FilterEngine.ClassifyResult r =
                                        FilterEngine.classifySources(sources, 8, autoFilter);
                                hidden.addAll(r.hidden);
                                featured.addAll(r.featured);
                                configId = uri.toString();
                                Prefs.setConfigUrl(MainActivity.this, configId);
                                Catalog.mapItemsToSources(catalog, sources);
                                savePrefs();
                                status("已导入配置：" + sources.size() + " 个源");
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
