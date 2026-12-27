package com.github.tvbox.osc.ui.activity;

import android.content.Intent;
import android.text.TextUtils;
import android.view.View;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.pin.search.TmdbSearchController;

/**
 * v3.1.4 搜索新结果页：薄壳，只负责把结果区绑定到 {@link TmdbSearchController}。
 *
 * <p>无左侧源栏 / 无分词 / 无站点筛选 / 不显示旧「搜索完成 N · 源 X/X」状态；不启动旧全源
 * 搜索任务（不创建 SourceViewModel、不调 JsLoader/OkGo search、无源轮询与分词）。</p>
 */
public class FastSearchActivity extends BaseActivity {

    private TmdbSearchController controller;
    private boolean bound;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_fast_search;
    }

    @Override
    protected void init() {
        View resultRoot = findViewById(R.id.tmdbResult);
        controller = new TmdbSearchController();
        controller.bind(this, resultRoot, new Runnable() {
            @Override
            public void run() {
                finish();
            }
        });
        bound = resultRoot != null;
        String title = readTitle(getIntent());
        if (!TextUtils.isEmpty(title)) controller.search(title);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) return;
        setIntent(intent);
        String title = readTitle(intent);
        if (!TextUtils.isEmpty(title) && controller != null && bound) {
            controller.search(title);
        }
    }

    /** 兼容入口：优先 {@code title}，其次 {@code key}（旧调用方）。 */
    private static String readTitle(Intent intent) {
        if (intent == null) return "";
        String title = intent.getStringExtra("title");
        if (TextUtils.isEmpty(title)) title = intent.getStringExtra("key");
        return title == null ? "" : title.trim();
    }

    @Override
    protected void onDestroy() {
        if (controller != null) controller.destroy();
        controller = null;
        super.onDestroy();
    }
}
