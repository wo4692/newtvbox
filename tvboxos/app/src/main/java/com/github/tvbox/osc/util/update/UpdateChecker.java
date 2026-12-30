package com.github.tvbox.osc.util.update;

import android.content.Context;
import android.text.TextUtils;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.pin.PinConfig;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * v3.1.28：「关于」弹窗内的版本检查（仅检查并提示，不下载 APK、不安装、不新增权限）。
 *
 * <p>唯一数据源来自关于页已展示的本仓库地址 {@code R.string.about_repo}，在其后拼
 * {@code /releases.atom}；禁止任何其它域名、端口、镜像、代理或可配置入口。
 * 重定向亦仅限与仓库同 origin 的地址，否则直接判定检查失败。</p>
 *
 * <p>后台单线程 daemon 执行（8 秒超时），结果回主线程；仅成功结果缓存 10 分钟，
 * 失败不缓存以便「重试」立即生效。版本比较采用语义化三元组逐段比较
 * {@code BuildConfig.VERSION_NAME} 与远端 tag，仅严格更高才判新版，禁止降级。</p>
 */
public final class UpdateChecker {

    public enum State {
        /** 发现新版本（语义化三元组严格大于 BuildConfig.VERSION_NAME）。 */
        NEW_VERSION,
        /** 已是最新（含远端版本更低或等于本地，禁止降级）。 */
        UP_TO_DATE,
        /** 网络失败 / 超时 / Atom 解析失败，仅提示「无法检查更新」。 */
        FAILED
    }

    public static final class CheckResult {
        public final State state;
        public final String remoteVersionName;
        public final boolean fromCache;

        private CheckResult(State state, String remoteVersionName, boolean fromCache) {
            this.state = state;
            this.remoteVersionName = remoteVersionName == null ? "" : remoteVersionName;
            this.fromCache = fromCache;
        }

        static CheckResult of(State state, String name) {
            return new CheckResult(state, name, false);
        }

        static CheckResult cached(CheckResult src) {
            return src == null ? null
                    : new CheckResult(src.state, src.remoteVersionName, true);
        }
    }

    public interface Callback {
        void onResult(CheckResult result);
    }

    private static final long TIMEOUT_S = 8L;
    private static final long CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(10L);
    private static final int MAX_REDIRECTS = 3;
    private static final long MAX_FEED_BYTES = 2L * 1024L * 1024L;
    private static final int READ_BUFFER_BYTES = 8192;

    private static final Pattern VERSION_PATTERN =
            Pattern.compile("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:[^0-9].*)?$", Pattern.CASE_INSENSITIVE);
    private static final String[] PRERELEASE_TOKENS = {
            "draft", "pre-release", "prerelease", "preview",
            "alpha", "beta", "-rc", ".rc", "nightly", "snapshot"
    };

    private static final ExecutorService CHECK_IO = Executors.newSingleThreadExecutor(
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "app-update-check");
                    t.setDaemon(true);
                    return t;
                }
            });

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build();

    private static CheckResult sCachedResult;
    private static long sCachedAt;

    private UpdateChecker() {
    }

    /** 常规检查：允许命中 10 分钟成功缓存。 */
    public static void checkAsync(final Context context, final Callback callback) {
        checkAsync(context, false, callback);
    }

    /** 异步检查：{@code force=true} 跳过缓存强制刷新；失败永远不写入缓存。 */
    public static void checkAsync(final Context context, final boolean force,
                                  final Callback callback) {
        final Context appCtx = context == null ? null : context.getApplicationContext();
        if (!force) {
            CheckResult hit = peekCache();
            if (hit != null) {
                post(callback, hit);
                return;
            }
        }
        if (appCtx == null) {
            post(callback, CheckResult.of(State.FAILED, ""));
            return;
        }
        try {
            CHECK_IO.execute(new Runnable() {
                @Override
                public void run() {
                    CheckResult result = checkBlocking(appCtx);
                    putCache(result);
                    post(callback, result);
                }
            });
        } catch (Throwable th) {
            post(callback, CheckResult.of(State.FAILED, ""));
        }
    }

    private static void post(final Callback callback, final CheckResult result) {
        if (callback == null) return;
        PinConfig.MAIN.post(new Runnable() {
            @Override
            public void run() {
                callback.onResult(result);
            }
        });
    }

    private static synchronized CheckResult peekCache() {
        if (sCachedResult == null) return null;
        if (System.currentTimeMillis() - sCachedAt > CACHE_TTL_MS) {
            sCachedResult = null;
            sCachedAt = 0L;
            return null;
        }
        return CheckResult.cached(sCachedResult);
    }

    /** 仅缓存成功结果（NEW_VERSION / UP_TO_DATE），FAILED 直接返回不缓存。 */
    private static synchronized void putCache(CheckResult result) {
        if (result == null || result.state == State.FAILED) return;
        sCachedResult = result;
        sCachedAt = System.currentTimeMillis();
    }

    private static CheckResult checkBlocking(Context context) {
        try {
            String repo = context.getString(R.string.about_repo).trim();
            while (repo.endsWith("/")) repo = repo.substring(0, repo.length() - 1);
            HttpUrl base = HttpUrl.parse(repo);
            if (base == null) return CheckResult.of(State.FAILED, "");
            HttpUrl feed = HttpUrl.parse(repo + "/releases.atom");
            if (feed == null || !sameOrigin(base, feed)) {
                return CheckResult.of(State.FAILED, "");
            }
            String xml = fetchAtom(base, feed);
            if (TextUtils.isEmpty(xml)) return CheckResult.of(State.FAILED, "");
            return parseAtom(base, xml);
        } catch (Throwable ignored) {
            // 失败不弹错误栈，仅由上层展示「无法检查更新」
            return CheckResult.of(State.FAILED, "");
        }
    }

    /** 仅允许同 scheme/host/port 的有限次重定向，杜绝跳转到任何第三方域名。 */
    private static String fetchAtom(HttpUrl origin, HttpUrl start) throws IOException {
        HttpUrl current = start;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            Request request = new Request.Builder()
                    .url(current)
                    .get()
                    .header("Accept", "application/atom+xml, application/xml, text/xml")
                    .header("User-Agent", "TVBox-UpdateChecker")
                    .build();
            Response response = HTTP.newCall(request).execute();
            try {
                int code = response.code();
                if (code >= 300 && code < 400) {
                    String location = response.header("Location");
                    HttpUrl next = location == null ? null : current.resolve(location);
                    if (next == null || !sameOrigin(origin, next)) return "";
                    current = next;
                    continue;
                }
                if (code != 200 || response.body() == null) return "";
                long len = response.body().contentLength();
                if (len > MAX_FEED_BYTES) return "";
                return readCapped(response.body().byteStream());
            } finally {
                response.close();
            }
        }
        return "";
    }

    /** 流式读取并硬性截断：chunked 无 Content-Length 时同样不会超过 MAX_FEED_BYTES。 */
    private static String readCapped(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[READ_BUFFER_BYTES];
        int read;
        while ((read = in.read(buf)) != -1) {
            if (out.size() + read > MAX_FEED_BYTES) return "";
            out.write(buf, 0, read);
        }
        return new String(out.toByteArray(), "UTF-8");
    }

    private static boolean sameOrigin(HttpUrl a, HttpUrl b) {
        if (a == null || b == null) return false;
        return a.scheme().equalsIgnoreCase(b.scheme())
                && a.host().equalsIgnoreCase(b.host())
                && a.port() == b.port();
    }

    /** 解析 Atom feed 中的 release entry，取语义化版本最大的非 draft/prerelease 正式版。 */
    private static CheckResult parseAtom(HttpUrl origin, String xml)
            throws XmlPullParserException, IOException {
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        factory.setNamespaceAware(false);
        XmlPullParser parser = factory.newPullParser();
        parser.setInput(new StringReader(xml));

        boolean inEntry = false;
        String title = "";
        String link = "";
        int[] bestVersion = null;
        String bestName = "";
        int[] localVersion = parseVersion(BuildConfig.VERSION_NAME);
        int event;
        while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String tag = parser.getName();
                if ("entry".equals(tag)) {
                    inEntry = true;
                    title = "";
                    link = "";
                } else if (inEntry && "title".equals(tag)) {
                    title = readText(parser);
                } else if (inEntry && "link".equals(tag)) {
                    String rel = parser.getAttributeValue(null, "rel");
                    String href = parser.getAttributeValue(null, "href");
                    if (!TextUtils.isEmpty(href)
                            && (TextUtils.isEmpty(rel) || "alternate".equals(rel))) {
                        link = href;
                    }
                }
            } else if (event == XmlPullParser.END_TAG && "entry".equals(parser.getName())) {
                inEntry = false;
                if (!isRepoReleaseLink(origin, link)) continue;
                String tag = lastPathSegment(link);
                // 仅对 title 与 link 最后一段 tag 做预发布/草稿判定，不对整条 URL 匹配关键字
                if (isPrereleaseOrDraft(title) || isPrereleaseOrDraft(tag)) continue;
                int[] v = parseVersion(title);
                if (v == null) v = parseVersion(tag);
                if (v == null) continue;
                if (bestVersion == null || compareSemver(v, bestVersion) > 0) {
                    bestVersion = v;
                    bestName = v[0] + "." + v[1] + "." + v[2];
                }
            }
        }
        if (bestVersion == null) return CheckResult.of(State.FAILED, "");
        // 语义化三元组逐段比较；本地版本号不可解析时保守判「已是最新」，禁止误报/降级
        if (localVersion == null || compareSemver(bestVersion, localVersion) <= 0) {
            return CheckResult.of(State.UP_TO_DATE, bestName);
        }
        return CheckResult.of(State.NEW_VERSION, bestName);
    }

    private static String readText(XmlPullParser parser) throws IOException, XmlPullParserException {
        StringBuilder sb = new StringBuilder();
        int event;
        while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.TEXT) {
                sb.append(parser.getText());
            } else if (event == XmlPullParser.END_TAG) {
                break;
            }
        }
        return sb.toString().trim();
    }

    /** 同 origin + 仓库路径前缀（如 /wo4692/newtvbox）+ /releases/tag/，防止同 host 其它仓库误收。 */
    private static boolean isRepoReleaseLink(HttpUrl origin, String link) {
        if (TextUtils.isEmpty(link)) return false;
        HttpUrl url = HttpUrl.parse(link);
        if (url == null || !sameOrigin(origin, url)) return false;
        String originPath = origin.encodedPath();
        while (originPath.endsWith("/")) {
            originPath = originPath.substring(0, originPath.length() - 1);
        }
        String path = url.encodedPath();
        return path.startsWith(originPath + "/releases/tag/");
    }

    private static String lastPathSegment(String link) {
        if (TextUtils.isEmpty(link)) return "";
        int slash = link.lastIndexOf('/');
        return slash >= 0 ? link.substring(slash + 1) : link;
    }

    private static boolean isPrereleaseOrDraft(String raw) {
        if (TextUtils.isEmpty(raw)) return false;
        String lower = raw.toLowerCase(Locale.ROOT);
        for (String token : PRERELEASE_TOKENS) {
            if (lower.contains(token)) return true;
        }
        return false;
    }

    /** 从 tag / title 提取 {@code v?(\d+)\.(\d+)\.(\d+)}，返回 [major, minor, patch]。 */
    private static int[] parseVersion(String raw) {
        if (TextUtils.isEmpty(raw)) return null;
        Matcher m = VERSION_PATTERN.matcher(raw.trim());
        if (!m.matches()) return null;
        try {
            int major = Integer.parseInt(m.group(1));
            int minor = Integer.parseInt(m.group(2));
            int patch = Integer.parseInt(m.group(3));
            if (major < 0 || minor < 0 || patch < 0 || major > 999 || minor > 999 || patch > 9999) {
                return null;
            }
            return new int[]{major, minor, patch};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** 语义化版本三元组逐段比较：a > b 返回正数，a < b 返回负数，相等返回 0。 */
    private static int compareSemver(int[] a, int[] b) {
        if (a == null || b == null || a.length < 3 || b.length < 3) return 0;
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) return a[i] > b[i] ? 1 : -1;
        }
        return 0;
    }
}
