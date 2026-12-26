package com.github.tvbox.osc.util;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.SourceBean;
import com.orhanobut.hawk.Hawk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 左栏数据源定制管理（按配置地址维度持久化）：
 * - 显示 / 不显示（收纳进「不常用频道」，可恢复）
 * - 显示源自定义排序
 * - 精选：自动推荐 + 手动指定
 * - 网盘等需绑定账号源的失效风险诊断与绑定标记
 */
public final class SourceManager {

    private SourceManager() {
    }

    private static final String KEY_HIDDEN = "src_mgr_hidden_v1";
    private static final String KEY_ORDER = "src_mgr_order_v1";
    private static final String KEY_FEATURED = "src_mgr_featured_v1";
    private static final String KEY_BOUND = "src_mgr_bound_v1";
    private static final String SEP = "\u0001";
    private static final int AUTO_FEATURED_LIMIT = 6;
    private static final int FEATURED_LIMIT = 8;

    private static String api() {
        String api = Hawk.get(HawkConfig.API_URL, "");
        return api == null ? "" : api;
    }

    private static String tag(String api, String key) {
        return api + SEP + (key == null ? "" : key);
    }

    private static ArrayList<String> read(String storageKey) {
        try {
            ArrayList<String> list = Hawk.get(storageKey, new ArrayList<String>());
            if (list == null) return new ArrayList<>();
            return new ArrayList<>(list);
        } catch (Throwable th) {
            return new ArrayList<>();
        }
    }

    private static void write(String storageKey, ArrayList<String> list) {
        Hawk.put(storageKey, list);
    }

    private static ArrayList<String> keysFor(ArrayList<String> raw, String api) {
        ArrayList<String> result = new ArrayList<>();
        String prefix = api + SEP;
        for (String s : raw) {
            if (s != null && s.startsWith(prefix)) {
                result.add(s.substring(prefix.length()));
            }
        }
        return result;
    }

    private static void putLocalKeys(String storageKey, List<String> keys) {
        String api = api();
        ArrayList<String> raw = read(storageKey);
        ArrayList<String> next = new ArrayList<>();
        String prefix = api + SEP;
        for (String s : raw) {
            if (s != null && !s.startsWith(prefix)) next.add(s);
        }
        for (String k : keys) {
            if (k != null && !k.isEmpty()) next.add(tag(api, k));
        }
        write(storageKey, next);
    }

    // ---------- 不常用频道（隐藏） ----------

    public static List<String> getHidden() {
        return keysFor(read(KEY_HIDDEN), api());
    }

    public static boolean isHidden(String key) {
        if (key == null || key.isEmpty()) return false;
        return getHidden().contains(key);
    }

    public static void hide(String key) {
        if (key == null || key.isEmpty()) return;
        List<String> hidden = getHidden();
        if (!hidden.contains(key)) {
            hidden.add(key);
            putLocalKeys(KEY_HIDDEN, hidden);
        }
        ensureHomeValid();
    }

    public static void restore(String key) {
        if (key == null || key.isEmpty()) return;
        List<String> hidden = getHidden();
        if (hidden.remove(key)) {
            putLocalKeys(KEY_HIDDEN, hidden);
        }
        // 恢复到显示清单末尾（若此前有排序记录则保留原位置）
        List<String> order = keysFor(read(KEY_ORDER), api());
        if (!order.isEmpty() && !order.contains(key)) {
            order.add(key);
            putLocalKeys(KEY_ORDER, order);
        }
    }

    /** 若当前首页源被隐藏或不存在，自动切换到第一个显示中的源。 */
    public static void ensureHomeValid() {
        try {
            SourceBean home = ApiConfig.get().getHomeSourceBean();
            String homeKey = home == null ? "" : home.getKey();
            List<SourceBean> visible = getVisibleSources();
            if (visible.isEmpty()) return;
            boolean valid = !homeKey.isEmpty() && !isHidden(homeKey) && ApiConfig.get().getSource(homeKey) != null;
            if (!valid) {
                ApiConfig.get().setSourceBean(visible.get(0));
            }
        } catch (Throwable ignored) {
        }
    }

    /** 所有被收纳进「不常用频道」的源（按原始配置顺序）。 */
    public static List<SourceBean> getHiddenSources() {
        List<SourceBean> result = new ArrayList<>();
        try {
            List<SourceBean> all = ApiConfig.get().getSourceBeanList();
            if (all == null) return result;
            Set<String> hidden = new HashSet<>(getHidden());
            for (SourceBean bean : all) {
                if (bean != null && hidden.contains(bean.getKey())) result.add(bean);
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    // ---------- 显示源与排序 ----------

    /** 当前显示（非不常用）的数据源，按用户自定义顺序，未排序时自动精选靠前。 */
    public static List<SourceBean> getVisibleSources() {
        List<SourceBean> result = new ArrayList<>();
        try {
            List<SourceBean> all = ApiConfig.get().getSourceBeanList();
            if (all == null || all.isEmpty()) return result;
            Set<String> hidden = new HashSet<>(getHidden());
            LinkedHashMap<String, SourceBean> visibleMap = new LinkedHashMap<>();
            for (SourceBean bean : all) {
                if (bean != null && !hidden.contains(bean.getKey())) {
                    visibleMap.put(bean.getKey(), bean);
                }
            }
            List<String> order = keysFor(read(KEY_ORDER), api());
            if (order.isEmpty()) {
                Set<String> featured = new HashSet<>(getFeaturedKeysInternal(visibleMap));
                for (String key : visibleMap.keySet()) {
                    if (featured.contains(key)) result.add(visibleMap.get(key));
                }
                for (String key : visibleMap.keySet()) {
                    if (!featured.contains(key)) result.add(visibleMap.get(key));
                }
            } else {
                LinkedHashMap<String, SourceBean> rest = new LinkedHashMap<>(visibleMap);
                for (String key : order) {
                    SourceBean bean = rest.remove(key);
                    if (bean != null) result.add(bean);
                }
                result.addAll(rest.values());
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static void moveUp(String key) {
        moveBy(key, -1);
    }

    public static void moveDown(String key) {
        moveBy(key, 1);
    }

    /**
     * v3.1.1：上移/下移统一入口，返回是否真的发生了移动（到顶/到底返回 false，供连续点击时 Toast 提示）。
     */
    public static boolean moveBy(String key, int delta) {
        if (key == null || key.isEmpty() || delta == 0) return false;
        List<SourceBean> visible = getVisibleSources();
        List<String> keys = new ArrayList<>();
        for (SourceBean b : visible) keys.add(b.getKey());
        int idx = keys.indexOf(key);
        if (idx < 0) return false;
        int target = idx + delta;
        if (target < 0 || target >= keys.size()) return false;
        Collections.swap(keys, idx, target);
        putLocalKeys(KEY_ORDER, keys);
        return true;
    }

    // ---------- 精选（自动 + 手动） ----------

    public static boolean isManualFeatured(String key) {
        return key != null && !key.isEmpty() && keysFor(read(KEY_FEATURED), api()).contains(key);
    }

    public static void setManualFeatured(String key, boolean featured) {
        if (key == null || key.isEmpty()) return;
        List<String> list = keysFor(read(KEY_FEATURED), api());
        if (featured) {
            if (!list.contains(key)) list.add(key);
        } else {
            list.remove(key);
        }
        putLocalKeys(KEY_FEATURED, list);
    }

    public static boolean toggleManualFeatured(String key) {
        boolean next = !isManualFeatured(key);
        setManualFeatured(key, next);
        return next;
    }

    private static List<String> getFeaturedKeysInternal(LinkedHashMap<String, SourceBean> visibleMap) {
        List<String> manual = keysFor(read(KEY_FEATURED), api());
        List<String> result = new ArrayList<>();
        for (String k : manual) {
            if (visibleMap.containsKey(k) && !result.contains(k) && result.size() < FEATURED_LIMIT) {
                result.add(k);
            }
        }
        int autoCount = 0;
        for (SourceBean bean : visibleMap.values()) {
            if (result.contains(bean.getKey())) continue;
            if (FilterEngine.isAutoFeaturedCandidate(bean)) {
                result.add(bean.getKey());
                autoCount++;
                if (autoCount >= AUTO_FEATURED_LIMIT || result.size() >= FEATURED_LIMIT) break;
            }
        }
        return result;
    }

    public static boolean isFeatured(String key) {
        if (key == null || key.isEmpty()) return false;
        List<SourceBean> visible = getVisibleSources();
        LinkedHashMap<String, SourceBean> map = new LinkedHashMap<>();
        for (SourceBean b : visible) map.put(b.getKey(), b);
        return getFeaturedKeysInternal(map).contains(key);
    }

    // ---------- 网盘/账号绑定诊断 ----------

    public static boolean isAccountRequired(SourceBean bean) {
        return FilterEngine.isAccountRequired(bean);
    }

    public static boolean isBound(String key) {
        return key != null && !key.isEmpty() && keysFor(read(KEY_BOUND), api()).contains(key);
    }

    public static void setBound(String key, boolean bound) {
        if (key == null || key.isEmpty()) return;
        List<String> list = keysFor(read(KEY_BOUND), api());
        if (bound) {
            if (!list.contains(key)) list.add(key);
        } else {
            list.remove(key);
        }
        putLocalKeys(KEY_BOUND, list);
    }

    public static String badge(SourceBean bean) {
        if (bean == null) return "";
        StringBuilder sb = new StringBuilder();
        if (isFeatured(bean.getKey())) sb.append("★精选 ");
        if (isAccountRequired(bean)) {
            sb.append(isBound(bean.getKey()) ? "✔已绑定 " : "⚠需绑定账号 ");
        }
        return sb.toString();
    }

    public static String summary() {
        int display = getVisibleSources().size();
        int hidden = getHiddenSources().size();
        return display + " 个显示 / " + hidden + " 个不常用";
    }

    public static String displayName(SourceBean bean) {
        if (bean == null) return "";
        return bean.getName();
    }

    public static boolean matchesKeyword(SourceBean bean, String keyword) {
        if (bean == null) return false;
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (kw.isEmpty()) return true;
        return (bean.getName() + " " + bean.getKey()).toLowerCase(Locale.ROOT).contains(kw);
    }
}
