package com.github.tvbox.osc.pin;

import android.text.TextUtils;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 片名归一化工具（后端不下发 {@code normalized_title}，严格匹配需客户端自行归一）。
 * 规则：全半角统一（NFKC）+ 小写 + 去标点 + 去空白。
 */
public final class PinText {

    private PinText() {
    }

    public static String norm(String input) {
        if (TextUtils.isEmpty(input)) return "";
        String s;
        try {
            s = Normalizer.normalize(input, Normalizer.Form.NFKC);
        } catch (Throwable th) {
            s = input;
        }
        s = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    /**
     * 审查 N2：把异常文案收敛成可展示给用户的友好提示。
     * 过长 / 含 HTML、JSON、URL 等「非人话」内容时统一回落到 fallback。
     */
    public static String friendlyError(String raw, String fallback) {
        String fb = TextUtils.isEmpty(fallback) ? "网络或服务异常，请重试" : fallback;
        String m = raw == null ? "" : raw.trim();
        if (m.isEmpty()) return fb;
        if (m.length() > 40) return fb;
        if (m.indexOf('<') >= 0 || m.indexOf('>') >= 0 || m.indexOf('{') >= 0
                || m.indexOf("http") >= 0 || m.indexOf("www.") >= 0) {
            return fb;
        }
        return m;
    }
}
