package com.github.tvbox.osc.pin.content;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinException;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 自有内容库唯一出网口：固定 {@link ContentEndpoints#BASE}、15s 超时、指数退避重试、浏览器 UA。
 *
 * <p>所有请求先过 {@link ContentEndpoints} 白名单与参数黑名单；绝不传
 * {@code uid/user_id/hide_states/exclude/token}，绝不伪造 {@code CF-IPCountry}，
 * 也不读取 Hawk 中任何用户可配置的播放源地址。</p>
 */
public final class ContentLibraryClient {

    private static final int MAX_RETRY = 3;
    private static final long[] BACKOFF_MS = {1000L, 2000L, 4000L};
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private static volatile OkHttpClient sClient;

    private ContentLibraryClient() {
    }

    private static OkHttpClient client() {
        OkHttpClient c = sClient;
        if (c == null) {
            synchronized (ContentLibraryClient.class) {
                c = sClient;
                if (c == null) {
                    c = new OkHttpClient.Builder()
                            .connectTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .readTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .writeTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(false)
                            // 审查 #1：禁止 3xx 自动跳转，防止重定向绕过 BASE 与只读路径白名单
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .build();
                    sClient = c;
                }
            }
        }
        return c;
    }

    public static JSONObject get(String path, Map<String, String> query) throws PinException {
        return request("GET", path, query, null);
    }

    public static JSONObject post(String path, JSONObject body) throws PinException {
        return request("POST", path, null, body);
    }

    private static JSONObject request(String method, String path,
                                      Map<String, String> query, JSONObject body) throws PinException {
        boolean post = "POST".equals(method);
        String normalized = ContentEndpoints.normalize(path);
        if (!ContentEndpoints.isAllowed(normalized, post)) {
            throw new PinException("内容库端点不在只读白名单内", false, 0);
        }
        if (query != null) {
            for (Map.Entry<String, String> e : query.entrySet()) {
                if (e != null && ContentEndpoints.isForbiddenQueryKey(e.getKey())) {
                    throw new PinException("内容库请求包含禁传参数", false, 0);
                }
            }
        }
        // 审查 #8：递归校验嵌套 JSONObject / JSONArray，防御通过子对象夹带禁传字段
        if (body != null && hasForbiddenBodyFields(body, 0)) {
            throw new PinException("内容库请求包含禁传字段", false, 0);
        }
        String url = buildUrl(normalized, query);
        PinException last = null;
        for (int attempt = 0; attempt <= MAX_RETRY; attempt++) {
            if (attempt > 0) {
                if (Thread.currentThread().isInterrupted()) throw PinException.canceled();
                try {
                    Thread.sleep(BACKOFF_MS[Math.min(attempt - 1, BACKOFF_MS.length - 1)]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw PinException.canceled();
                }
            }
            try {
                return attemptOnce(method, url, body);
            } catch (PinException pe) {
                last = pe;
                if (!pe.retryable) throw pe;
            }
        }
        throw last != null ? last : new PinException("内容库请求失败", true, 0);
    }

    /** 递归检查 JSON 树中是否出现禁传字段（限制深度，避免异常嵌套导致栈溢出）。 */
    private static boolean hasForbiddenBodyFields(Object node, int depth) {
        if (node == null || depth > 8) return false;
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (ContentEndpoints.isForbiddenBodyKey(key)) return true;
                try {
                    if (hasForbiddenBodyFields(obj.opt(key), depth + 1)) return true;
                } catch (Throwable ignored) {
                    return true;
                }
            }
            return false;
        }
        if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                try {
                    if (hasForbiddenBodyFields(arr.opt(i), depth + 1)) return true;
                } catch (Throwable ignored) {
                    return true;
                }
            }
        }
        return false;
    }

    private static JSONObject attemptOnce(String method, String url, JSONObject body) throws PinException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", PinConfig.UA)
                .header("Accept", "application/json,text/plain,*/*");
        if ("POST".equals(method)) {
            builder.post(RequestBody.create(JSON, body == null ? "{}" : body.toString()));
        } else {
            builder.get();
        }
        Response response = null;
        try {
            response = client().newCall(builder.build()).execute();
            int code = response.code();
            String text = "";
            try {
                text = response.body() == null ? "" : response.body().string();
            } catch (IOException ioe) {
                throw new PinException("读取内容库响应失败", ioe, true);
            }
            if (code == 429 || (code >= 500 && code <= 599)) {
                throw new PinException("内容库繁忙 HTTP " + code, true, code);
            }
            if (code >= 300 && code < 400) {
                // 审查 #1：双保险，显式拒绝任何 3xx（不解析 Location、不跟随）
                throw new PinException("内容库响应重定向，已拒绝 HTTP " + code, false, code);
            }
            if (code >= 400) {
                throw new PinException("内容库请求失败 HTTP " + code, false, code);
            }
            return parseStrict(text);
        } catch (IOException ioe) {
            throw new PinException("内容库网络异常", ioe, true);
        } finally {
            if (response != null) {
                try {
                    response.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static JSONObject parseStrict(String text) throws PinException {
        if (TextUtils.isEmpty(text)) throw new PinException("内容库空响应", false, 0);
        String body = text.trim();
        if (body.isEmpty()) throw new PinException("内容库空响应", false, 0);
        char first = body.charAt(0);
        if (first == '{') {
            try {
                return new JSONObject(body);
            } catch (Throwable th) {
                throw new PinException("内容库响应非 JSON", true, 0);
            }
        }
        if (first == '[') {
            try {
                JSONObject wrapper = new JSONObject();
                wrapper.put("items", new JSONArray(body));
                return wrapper;
            } catch (Throwable th) {
                throw new PinException("内容库响应非 JSON", true, 0);
            }
        }
        throw new PinException("内容库响应非 JSON", true, 0);
    }

    private static String buildUrl(String path, Map<String, String> query) throws PinException {
        HttpUrl parsed = HttpUrl.parse(ContentEndpoints.BASE + path);
        if (parsed == null) throw new PinException("内容库地址不合法", false, 0);
        HttpUrl.Builder builder = parsed.newBuilder();
        if (query != null) {
            for (Map.Entry<String, String> e : query.entrySet()) {
                if (e == null || e.getKey() == null) continue;
                if (ContentEndpoints.isForbiddenQueryKey(e.getKey())) {
                    throw new PinException("内容库请求包含禁传参数", false, 0);
                }
                builder.addQueryParameter(e.getKey(), e.getValue() == null ? "" : e.getValue());
            }
        }
        return builder.build().toString();
    }
}
