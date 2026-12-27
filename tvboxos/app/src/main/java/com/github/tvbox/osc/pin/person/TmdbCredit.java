package com.github.tvbox.osc.pin.person;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinText;

/**
 * v3.1.2 TMDB 人物参演 / 执导作品（movie / tv 共用）。
 */
public final class TmdbCredit {

    public long tmdbId;
    /** "movie" 或 "tv"。 */
    public String mediaType = "movie";
    public String title = "";
    public String titleOrig = "";
    public int year;
    public String posterPath = "";
    public String character = "";
    public String job = "";
    public double popularity;

    public boolean isDirector() {
        return "Director".equalsIgnoreCase(job);
    }

    public String roleLabel() {
        if (isDirector()) return "导演";
        String c = PinText.safe(character);
        return TextUtils.isEmpty(c) ? "演员" : ("演员 · " + c);
    }
}
