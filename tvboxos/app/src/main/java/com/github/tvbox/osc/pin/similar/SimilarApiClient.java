package com.github.tvbox.osc.pin.similar;

import android.text.TextUtils;
import android.util.Log;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.pin.api.PinException;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 相似影片端点专用 HTTP 客户端（v3.1.36）。
 *
 * <p>与 {@code PinApiClient} 完全隔离：固定 {@link SimilarEndpoints#BASE}，
 * 禁止跟随重定向（防跳转到非白名单主机/路径），不带 Cookie / 认证头 / CF-IPCountry；
 * 仅 GET {@code /v1/similar?id=&limit=10&lang=zh}。</p>
 *
 * <p>404 单次即返不重试（{@code null} 表示「未就绪/无数据」），其他 HTTP 错误或
 * 非 JSON 响应抛 {@link PinException}，由 {@link SimilarRepository} 统一降级为纯隐藏。</p>
 */
public final class SimilarApiClient {

    private static final String TAG = "SimilarApi";

    private static volatile OkHttpClient sClient;

    private SimilarApiClient() {
    }

    private static OkHttpClient client() {
        OkHttpClient c = sClient;
        if (c == null) {
            synchronized (SimilarApiClient.class) {
                c = sClient;
                if (c == null) {
                    c = new OkHttpClient.Builder()
                            .connectTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .readTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .writeTimeout(PinConfig.TIMEOUT_S, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(false)
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .cookieJar(CookieJar.NO_COOKIES)
                            .cache(null)
                            .build();
                    sClient = c;
                }
            }
        }
        return c;
    }

    /**
     * 单次请求；{@code null} 表示 HTTP 404（未就绪，不重试、不缓存）。
     */
    public static JSONObject getSimilar(long signedId, int limit, String lang) throws PinException {
        String url = SimilarEndpoints.buildSimilarUrl(signedId, limit, lang);
        if (url == null) {
            throw new PinException("相似影片请求不在白名单内", false, 0);
        }
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", PinConfig.UA)
                .header("Accept", "application/json")
                .get()
                .build();

        Response response = null;
        try {
            response = client().newCall(request).execute();
            int code = response.code();
            if (code == 404) {
                Log.i(TAG, "similar 404, hide section");
                return null;
            }
            // 先判状态码再读 body：5xx 等错误页无需全量读进内存，finally 直接 close
            if (code < 200 || code >= 300) {
                Log.i(TAG, "similar HTTP " + code);
                throw new PinException("相似影片请求失败 HTTP " + code, false, code);
            }
            String text = response.body() == null ? "" : response.body().string();
            return parseStrict(text);
        } catch (IOException ioe) {
            Log.i(TAG, "similar 网络异常: " + ioe.getMessage());
            throw new PinException("相似影片网络异常", ioe, false);
        } finally {
            if (response != null) {
                try {
                    response.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 严格解析：trim 后首字符必须是 '{'，杜绝 HTML 错误页 / 重定向页混入。 */
    private static JSONObject parseStrict(String body) throws PinException {
        if (TextUtils.isEmpty(body)) throw new PinException("相似影片空响应", false, 0);
        String text = body.trim();
        if (text.isEmpty() || text.charAt(0) != '{') {
            Log.i(TAG, "similar 非 JSON 响应");
            throw new PinException("相似影片响应非 JSON 对象", false, 0);
        }
        try {
            return new JSONObject(text);
        } catch (Throwable th) {
            Log.i(TAG, "similar JSON 解析失败: " + th.getMessage());
            throw new PinException("相似影片 JSON 解析失败", false, 0);
        }
    }
}
