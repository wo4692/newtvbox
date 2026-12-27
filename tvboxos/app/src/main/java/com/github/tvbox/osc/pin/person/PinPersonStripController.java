package com.github.tvbox.osc.pin.person;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.PinText;
import com.github.tvbox.osc.pin.api.PinException;
import com.github.tvbox.osc.pin.tmdb.TmdbClient;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

/**
 * v3.1.2 搜索页 / 快搜页共用的「影人」横条控制器。
 *
 * <p>异步请求走 {@link PinConfig#IO}，主线程按 seq 校验回投；失败或空结果静默隐藏横条，
 * 不 Toast、不覆盖影片结果状态、不主动抢焦点。</p>
 */
public final class PinPersonStripController {

    public interface Callback {
        /** 影人请求结束（成功/空/失败均回调一次）。 */
        void onPersonState(boolean hasPersons, boolean finished);
    }

    private Context context;
    private View section;
    private TextView header;
    private TvRecyclerView rv;
    private TmdbPersonAdapter adapter;
    private Callback callback;
    private int ownSeq;
    private int expectedPageSeq;
    private boolean personDone;
    private boolean hasPersons;

    public void bind(Context ctx, View sectionView, TextView headerView, TvRecyclerView rvView,
                     View nextFocusDown, Callback cb) {
        this.context = ctx;
        this.section = sectionView;
        this.header = headerView;
        this.rv = rvView;
        this.callback = cb;
        this.ownSeq = 0;
        this.personDone = true;
        this.hasPersons = false;
        if (section != null) section.setVisibility(View.GONE);
        if (rv == null) return;
        rv.setHasFixedSize(true);
        rv.setLayoutManager(new V7LinearLayoutManager(ctx, 0, false));
        adapter = new TmdbPersonAdapter();
        rv.setAdapter(adapter);
        adapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter a, View view, int position) {
                FastClickCheckUtil.check(view);
                if (adapter == null || position < 0 || position >= adapter.getData().size()) return;
                TmdbPerson.Item person = adapter.getData().get(position);
                PersonEntry.open(context, person.id, person.pickName());
            }
        });
        if (nextFocusDown != null) {
            if (rv != null) rv.setNextFocusDownId(nextFocusDown.getId());
            if (section != null) section.setNextFocusDownId(nextFocusDown.getId());
        }
    }

    /** 发起一次影人搜索；{@code pageSeq} 为页面侧代际号，防止旧搜索回投。 */
    public void submit(final String query, final int pageSeq) {
        final int seq = ++ownSeq;
        expectedPageSeq = pageSeq;
        personDone = false;
        hasPersons = false;
        setPersons(null);
        final String rawQuery = PinText.safe(query);
        String cleaned = PinText.cleanTitleForTmdb(rawQuery);
        final String q = TextUtils.isEmpty(cleaned) ? rawQuery : cleaned;
        if (TextUtils.isEmpty(q) || !TmdbClient.available()) {
            personDone = true;
            notifyState();
            return;
        }
        PinConfig.IO.execute(new Runnable() {
            @Override
            public void run() {
                List<TmdbPerson.Item> persons = null;
                try {
                    persons = TmdbPersonClient.searchPerson(q, 1);
                } catch (PinException ignored) {
                } catch (Throwable ignored) {
                }
                final List<TmdbPerson.Item> result = persons;
                PinConfig.MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (seq != ownSeq || pageSeq != expectedPageSeq) return;
                        setPersons(result);
                        personDone = true;
                        notifyState();
                    }
                });
            }
        });
    }

    public void setPersons(List<TmdbPerson.Item> persons) {
        hasPersons = persons != null && !persons.isEmpty();
        if (section == null || rv == null || adapter == null) return;
        if (!hasPersons) {
            adapter.setNewData(new ArrayList<TmdbPerson.Item>());
            section.setVisibility(View.GONE);
            return;
        }
        if (header != null) {
            header.setText(R.string.pin_person_section_title);
            header.setVisibility(View.VISIBLE);
        }
        adapter.setNewData(new ArrayList<TmdbPerson.Item>(persons));
        section.setVisibility(View.VISIBLE);
    }

    public void clear() {
        ownSeq++;
        personDone = true;
        hasPersons = false;
        setPersons(null);
    }

    /** 取消：递增代际号屏蔽在途回调，隐藏横条（不主动抢焦点）。 */
    public void cancel() {
        clear();
    }

    public boolean isDone() {
        return personDone;
    }

    public boolean hasPersons() {
        return hasPersons;
    }

    private void notifyState() {
        if (callback != null) callback.onPersonState(hasPersons, personDone);
    }
}
