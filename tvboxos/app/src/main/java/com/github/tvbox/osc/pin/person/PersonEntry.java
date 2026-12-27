package com.github.tvbox.osc.pin.person;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * v3.1.2 人物详情页跳转出口。
 */
public final class PersonEntry {

    public static final String EXTRA_PERSON_ID = "person_id";
    public static final String EXTRA_PERSON_NAME = "person_name";

    private PersonEntry() {
    }

    public static void open(Context c, long personId, String name) {
        if (c == null || personId <= 0) return;
        if (c instanceof Activity) {
            Activity a = (Activity) c;
            if (a.isFinishing() || a.isDestroyed()) return;
        }
        Intent intent = new Intent(c, PersonDetailActivity.class);
        Bundle b = new Bundle();
        b.putLong(EXTRA_PERSON_ID, personId);
        b.putString(EXTRA_PERSON_NAME, name == null ? "" : name);
        intent.putExtras(b);
        c.startActivity(intent);
    }

    /** v3.1.6：打开人物「全部电影 / 全部电视剧」海报网格页。 */
    public static void openCredits(Context c, long personId, String name, String mediaType) {
        if (c == null || personId <= 0) return;
        if (c instanceof Activity) {
            Activity a = (Activity) c;
            if (a.isFinishing() || a.isDestroyed()) return;
        }
        Intent intent = new Intent(c, PersonCreditsActivity.class);
        Bundle b = new Bundle();
        b.putLong(PersonCreditsActivity.EXTRA_PERSON_ID, personId);
        b.putString(PersonCreditsActivity.EXTRA_PERSON_NAME, name == null ? "" : name);
        b.putString(PersonCreditsActivity.EXTRA_MEDIA_TYPE, "tv".equals(mediaType) ? "tv" : "movie");
        intent.putExtras(b);
        c.startActivity(intent);
    }
}
