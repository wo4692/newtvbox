package com.tvbox.newtvbox;

import java.util.ArrayList;
import java.util.List;

public class MediaItem {
    public String title = "";
    public String mediaType = "movie";   // movie / tv
    public double rating = 0;
    public List<String> genres = new ArrayList<String>();
    public String sourceKey = "";
    public String sourceName = "";
    public String year = "";
    public String desc = "";
    public String playUrl = "";
}
