package com.github.tvbox.osc.bean;

import com.thoughtworks.xstream.annotations.XStreamAlias;
import com.thoughtworks.xstream.annotations.XStreamAsAttribute;
import com.thoughtworks.xstream.annotations.XStreamConverter;
import com.thoughtworks.xstream.annotations.XStreamImplicit;
import com.thoughtworks.xstream.converters.extended.ToAttributedValueConverter;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * @author pj567
 * @date :2020/12/18
 * @description:
 */
@XStreamAlias("class")
public class MovieSort implements Serializable {
    @XStreamImplicit(itemFieldName = "ty")
    public List<SortData> sortList;

    @XStreamAlias("ty")
    @XStreamConverter(value = ToAttributedValueConverter.class, strings = {"name"})
    public static class SortData implements Serializable, Comparable<SortData> {
        @XStreamAsAttribute
        public String id;
        public String name;
        public int sort = -1;
        public boolean select = false;
        public ArrayList<SortFilter> filters = new ArrayList<>();
        public HashMap<String, String> filterSelect = new HashMap<>();
        /** 类型（genre）筛选多选值，按点击顺序保存，与其它筛选项共用时以单选为准。 */
        public HashMap<String, ArrayList<String>> filterMultiSelect = new HashMap<>();
        /** 评分下限：0 不限，6/7/8/9 对应 6+/7+/8+/9+（v3.1.1 起 GridFragment 不再写入）。 */
        public int minRating = 0;
        /** v3.1.1 本地库题材位图（电影 19 位 / 剧集 16 位，按 LocalCategory 解释，多选 AND）。 */
        public int pinGenreMask = 0;
        /** v3.1.1 本地库评分位图：bit0 6~7 / bit1 7~8 / bit2 8~9 / bit3 9+（多选并集）。 */
        public int pinScoreMask = 0;
        public String flag; // 类型

        public SortData() {
        }

        public SortData(String id, String name) {
            this.id = id;
            this.name = name;
        }

        public int filterSelectCount() {
            int count = 0;
            if (filterMultiSelect != null) {
                for (ArrayList<String> list : filterMultiSelect.values()) {
                    if (list != null && !list.isEmpty()) count++;
                }
            }
            if (filterSelect != null) {
                for (String key : filterSelect.keySet()) {
                    if (filterMultiSelect != null && filterMultiSelect.containsKey(key)) continue;
                    String filter = filterSelect.get(key);
                    if (filter != null && !filter.isEmpty()) count++;
                }
            }
            if (minRating > 0) count++;
            if (pinGenreMask != 0) count++;
            if (pinScoreMask != 0) count++;
            return count;
        }

        @Override
        public int compareTo(SortData o) {
            return this.sort - o.sort;
        }

        @Override
        public String toString() {
            return "SortData{" +
                    "id='" + id + '\'' +
                    ", name='" + name + '\'' +
                    ", sort=" + sort +
                    ", select=" + select +
                    ", filters=" + filters +
                    ", filterSelect=" + filterSelect +
                    ", flag='" + flag + '\'' +
                    '}';
        }
    }

    public static class SortFilter {
        public String key;
        public String name;
        public LinkedHashMap<String, String> values;

        @Override
        public String toString() {
            return "SortFilter{" +
                    "key='" + key + '\'' +
                    ", name='" + name + '\'' +
                    ", values=" + values +
                    '}';
        }
    }

}