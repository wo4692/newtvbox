package com.github.tvbox.osc.pin.api;

import android.text.TextUtils;

import com.github.tvbox.osc.pin.PinConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 片库 API 的唯一出网口：UA、15s 超时、重试退避、JSON 解析保护都在这里。
 *
 * <p>重试策略（对齐后端实测稳定性）：仅对 网络异常 / 429 / 5xx / 非 JSON / {@code error code: 1102}
 * 重试，指数退避 1s → 2s → 4s，最多 3 次；<b>400 参数错误不重试</b>。</p>
 */
public final class PinApiClient {

    private static final int MAX_RETRY = 3;
    private static final long[] BACKOFF_MS = {1000L, 2000L, 4000L};
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private static volatile OkHttpClient sClient;

    private PinApiClient() {
    }

    private static OkHttpClient client() {
        OkHttpClient c = sClient;
        if (c == null) {
            synchronized (PinApiClient.class) {
                c = sClient;
                if (c == null) {
                    c = new OkHttpClient.Builder()
                            .connectTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .readTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .writeTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(false)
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

    public static JSONObject post(String path, Map<String, String> query, JSONObject body) throws PinException {
        return request("POST", path, query, body);
    }

    private static JSONObject request(String method, String path, Map<String, String> query, JSONObject body)
            throws PinException {
        String url = buildUrl(path, query);
        PinException last = null;
        for (int attempt = 0; attempt <= MAX_RETRY; attempt++) {
            if (attempt > 0) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new PinException("请求已取消", false, 0);
                }
                try {
                    Thread.sleep(BACKOFF_MS[Math.min(attempt - 1, BACKOFF_MS.length - 1)]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new PinException("请求已取消", false, 0);
                }
            }
            try {
                return attemptOnce(method, url, body);
            } catch (PinException e) {
                last = e;
                if (!e.retryable) throw e;
            }
        }
        throw last != null ? last : new PinException("请求失败", true, 0);
    }

    private static JSONObject attemptOnce(String method, String url, JSONObject body) throws PinException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", PinConfig.UA)
                .header("Accept", "application/json,text/plain,*/*");
        if ("POST".equals(method)) {
            String payload = body == null ? "{}" : body.toString();
            builder.post(RequestBody.create(JSON, payload));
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
                android.util.Log.i("PinApi", "读取响应失败: " + ioe.getMessage());
                throw new PinException("读取响应失败，请稍后重试", ioe, true);
            }
            if (text != null && text.contains("error code: 1102")) {
                throw new PinException("上游 1102 过载", true, code);
            }
            if (code == 429 || (code >= 500 && code <= 599)) {
                throw new PinException("服务端错误 HTTP " + code, true, code);
            }
            if (code >= 400) {
                // 审查 G8：响应体只进日志，不直接拼给 UI
                android.util.Log.i("PinApi", "请求失败 HTTP " + code + " body=" + shortText(text));
                throw new PinException("请求失败（HTTP " + code + "）", false, code);
            }
            // 200 也可能返回 Cloudflare 错误 HTML，必须做 JSON 解析保护
            try {
                return parseStrict(text);
            } catch (PinException pe) {
                android.util.Log.i("PinApi", "响应非 JSON: " + shortText(text));
                throw new PinException("响应非 JSON，请稍后重试", pe, true);
            }
        } catch (IOException ioe) {
            android.util.Log.i("PinApi", "网络异常: " + ioe.getMessage());
            throw new PinException("网络异常，请检查网络后重试", ioe, true);
        } finally {
            if (response != null) {
                try {
                    response.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 严格解析：首字符必须是 '{' 或 '['，其余一律按异常处理（避免 HTML 错误页直接 crash）。 */
    private static JSONObject parseStrict(String body) throws PinException {
        if (TextUtils.isEmpty(body)) throw new PinException("空响应", false, 0);
        String text = body.trim();
        if (text.isEmpty()) throw new PinException("空响应", false, 0);
        char first = text.charAt(0);
        if (first == '{') {
            try {
                return new JSONObject(text);
            } catch (Throwable th) {
                throw new PinException("JSON 解析失败：" + th.getMessage(), false, 0);
            }
        }
        if (first == '[') {
            try {
                JSONArray array = new JSONArray(text);
                JSONObject wrapper = new JSONObject();
                wrapper.put("items", array);
                return wrapper;
            } catch (Throwable th) {
                throw new PinException("JSON 解析失败：" + th.getMessage(), false, 0);
            }
        }
        throw new PinException("响应不是 JSON 对象", false, 0);
    }

    private static String buildUrl(String path, Map<String, String> query) throws PinException {
        String base = PinConfig.pinBase();
        String full = base + (path == null ? "" : path);
        HttpUrl parsed = HttpUrl.parse(full);
        if (parsed == null) throw new PinException("片库地址不合法，请到设置页检查", false, 0);
        HttpUrl.Builder builder = parsed.newBuilder();
        if (query != null) {
            for (Map.Entry<String, String> entry : query.entrySet()) {
                if (entry == null || entry.getKey() == null) continue;
                String value = entry.getValue();
                builder.addQueryParameter(entry.getKey(), value == null ? "" : value);
            }
        }
        return builder.build().toString();
    }

    private static String shortText(String text) {
        if (text == null) return "";
        String t = text.replace('\n', ' ').replace('\r', ' ').trim();
        if (t.length() > 120) t = t.substring(0, 120) + "...";
        return t;
    }
}
