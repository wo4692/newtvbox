package com.github.tvbox.osc.pin.person;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinText;

import java.util.ArrayList;
import java.util.List;

/**
 * v3.1.2 TMDB 影人 / 人物详情 / 参演作品模型。
 *
 * <p>姓名展示优先级：中文名（name）→ 英文名（enName）→ 原文名（original_name），按 {@link PinText#norm}
 * 去重；简介中文为空时回退 {@code en-US} 英文简介。</p>
 */
public final class TmdbPerson {

    /** /3/search/person 结果条目。 */
    public static final class Item {
        public long id;
        public String name = "";
        public String originalName = "";
        public String enName = "";
        public String profilePath = "";
        public String knownForDepartment = "";
        public double popularity;
        /** v3.1.4：代表作（TMDB {@code known_for[].title/name} 前 2 项），用于区分同名影人。 */
        public List<String> knownFor = new ArrayList<>();

        public String pickName() {
            return TmdbPerson.pickName(name, enName, originalName);
        }

        /** 中文名 / 英文名 / 原文名（去重，最多 2 行用于横条副标题）。 */
        public List<String> nameLines() {
            return TmdbPerson.nameLines(name, enName, originalName);
        }

        public String departmentLabel() {
            return TmdbPerson.departmentLabel(knownForDepartment);
        }

        /** 代表作副文案：{@code 《A》 / 《B》}（无则空串）。 */
        public String knownForLabel() {
            return TmdbPerson.knownForLabel(knownFor, 2);
        }
    }

    /** /3/person/{id} 详情。 */
    public static final class Detail {
        public long id;
        public String name = "";
        public String originalName = "";
        public String enName = "";
        public String biography = "";
        public String biographyEn = "";
        public String birthday = "";
        public String placeOfBirth = "";
        public String knownForDepartment = "";
        public String profilePath = "";
        public List<TmdbCredit> movieCredits = new ArrayList<>();
        public List<TmdbCredit> tvCredits = new ArrayList<>();

        public String pickName() {
            return TmdbPerson.pickName(name, enName, originalName);
        }

        /** 中文名 → 英文名 → 原文名，逐行去重展示。 */
        public List<String> nameLines() {
            return TmdbPerson.nameLines(name, enName, originalName);
        }

        public String pickBiography() {
            return TextUtils.isEmpty(biography) ? biographyEn : biography;
        }
    }

    public static String pickName(String zh, String en, String orig) {
        String a = PinText.safe(zh);
        String b = PinText.safe(en);
        String c = PinText.safe(orig);
        if (!a.isEmpty()) return a;
        if (!b.isEmpty()) return b;
        return c;
    }

    public static List<String> nameLines(String zh, String en, String orig) {
        ArrayList<String> out = new ArrayList<>();
        addUnique(out, zh);
        addUnique(out, en);
        addUnique(out, orig);
        return out;
    }

    private static void addUnique(List<String> out, String raw) {
        String s = PinText.safe(raw);
        if (s.isEmpty()) return;
        String norm = PinText.norm(s);
        if (norm.isEmpty()) return;
        for (String existing : out) {
            if (norm.equals(PinText.norm(existing))) return;
        }
        out.add(s);
    }

    public static String departmentLabel(String department) {
        String d = PinText.safe(department);
        if (d.isEmpty()) return "演员 / 导演";
        if ("Acting".equalsIgnoreCase(d)) return "演员";
        if ("Directing".equalsIgnoreCase(d)) return "导演";
        return d;
    }

    /** v3.1.4：解析 TMDB {@code known_for} 数组的片名（取前 max 个，去重）。 */
    public static List<String> parseKnownFor(org.json.JSONArray array, int max) {
        List<String> out = new ArrayList<>();
        if (array == null || max <= 0) return out;
        for (int i = 0; i < array.length() && out.size() < max; i++) {
            org.json.JSONObject o = array.optJSONObject(i);
            if (o == null) continue;
            String t = PinText.safe(o.optString("title", ""));
            if (t.isEmpty()) t = PinText.safe(o.optString("name", ""));
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /** v3.1.4 G5：取 {@code also_known_as} 首个非空别名（填入 {@code Item.enName}，提升别名/英文名匹配）。 */
    public static String firstAlsoKnownAs(org.json.JSONArray array) {
        if (array == null) return "";
        for (int i = 0; i < array.length(); i++) {
            String s = PinText.safe(array.optString(i, ""));
            if (!s.isEmpty()) return s;
        }
        return "";
    }

    /** v3.1.4：代表作展示文案 {@code 《A》 / 《B》}。 */
    public static String knownForLabel(List<String> knownFor, int max) {
        if (knownFor == null || knownFor.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < knownFor.size() && i < max; i++) {
            String s = PinText.safe(knownFor.get(i));
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" / ");
            sb.append("《").append(s).append("》");
        }
        return sb.toString();
    }
}
