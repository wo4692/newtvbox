package com.github.tvbox.osc.pin.image;

import android.net.Uri;
import android.text.TextUtils;
import android.widget.ImageView;

import com.github.tvbox.osc.pin.PinConfig;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * v3.1.30 海报统一解析器：解决「搜索页有海报但简介页没有 / 相反情况 / 影人作品缺海报 /
 * 源站横图错配蓝色占位」等跨页面海报不一致问题。
 *
 * <p>统一口径：</p>
 * <ul>
 *   <li>{@link #normalizePath(String)}：剥掉 {@code image.tmdb.org/t/p/w\d+} 尺寸段得到相对路径，
 *       统一拼 {@link PinConfig#IMG_POSTER_HD}（w500）；兼容相对 {@code poster_path} 与完整 URL；
 *       非 TMDB 地址（源站 pic / base64 / 带 {@code @Headers=} 的 URL）原样保留；</li>
 *   <li>{@link #resolve(String, String, String)}：卡片优先级
 *       {@code poster → backdrop → 有效 sourcePic → 文字占位}，全部 {@code FIT_CENTER}（2:3 不裁切）；</li>
 *   <li>{@link #resolveDetail(String, String, String, String)}：详情大图竖版
 *       {@code posterHd} 优先（{@code FIT_CENTER}），仅无 poster 时退 {@code backdrop}（{@code CENTER_CROP}），
 *       绝不空白/拉伸；源站 pic 兜底时由 {@link ImgUtil#loadSourcePic} 做宽高比 &gt;1.3 校验；</li>
 *   <li>{@link #relativePath(String)}：提取 TMDB 相对路径，供缓存仅海报字段写回使用。</li>
 * </ul>
 */
public final class PosterResolver {

    /** 匹配 TMDB 任意尺寸前缀（w92/w185/w342/w500/w780/original…，此处统一收敛到 w500）。 */
    private static final Pattern TMDB_SIZE = Pattern.compile(
            "(?i)^(https?://image\\.tmdb\\.org/t/p/)(?:w\\d+|original)(/[^?@]+)");

    private PosterResolver() {
    }

    /** 海报解析结果：{@code url} 为空时 {@link ImgUtil} 落首字随机色文字占位。 */
    public static final class Result {
        public final String url;
        public final ImageView.ScaleType scaleType;
        /** true 表示来自源站 pic，需走 {@link ImgUtil#loadSourcePic} 的横图宽高比校验。 */
        public final boolean sourcePic;

        Result(String url, ImageView.ScaleType scaleType, boolean sourcePic) {
            this.url = url == null ? "" : url;
            this.scaleType = scaleType == null ? ImageView.ScaleType.FIT_CENTER : scaleType;
            this.sourcePic = sourcePic;
        }
    }

    /**
     * 把 TMDB 任意尺寸 URL 或相对 {@code poster_path} 归一为 w500 绝对 URL；
     * 非 TMDB 地址原样返回（trim 后）。
     */
    public static String normalizePath(String url) {
        if (TextUtils.isEmpty(url)) return "";
        String s = url.trim();
        Matcher m = TMDB_SIZE.matcher(s);
        if (m.find()) return PinConfig.IMG_POSTER_HD + m.group(2);
        if (s.startsWith("/") && !s.startsWith("//") && !s.contains("?")) {
            return PinConfig.IMG_POSTER_HD + s;
        }
        return s;
    }

    /**
     * 审查 #9：外源榜 {@code poster_url} 收敛，仅放行合法 http(s) 绝对地址、
     * {@code data:image/*}、工程既有 {@code proxy://} / {@code /proxy?} 与 {@code @Headers=} 形式；
     * 拒绝 javascript:/file:/协议相对 URL、空白/控制字符与非法 host，避免原样喂给 Glide。
     */
    public static String normalizeExternalPoster(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String s = raw.trim();
        if (s.startsWith("data:image/")) return s;
        String head = s.split("@", 2)[0].trim();
        if (hasEmptyProxyImgParam(head)) return "";
        if (head.startsWith("proxy://") || head.startsWith("/proxy?")) return s;
        if (head.startsWith("//")) return "";
        String lower = head.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return "";
        if (head.contains(" ") || head.contains("\r") || head.contains("\n")) return "";
        try {
            Uri uri = Uri.parse(head);
            if (TextUtils.isEmpty(uri.getHost())) return "";
        } catch (Throwable ignored) {
            return "";
        }
        return s;
    }

    /** 提取 TMDB 相对路径（如 {@code /abc.jpg}）；非 TMDB 地址返回空串，供缓存写回使用。 */
    public static String relativePath(String url) {
        if (TextUtils.isEmpty(url)) return "";
        String s = url.trim();
        Matcher m = TMDB_SIZE.matcher(s);
        if (m.find()) return m.group(2);
        if (s.startsWith("/") && !s.startsWith("//") && !s.contains("?")) return s;
        return "";
    }

    /** 源站 pic 是否值得尝试加载：空串 / 空代理图参数 / 明显非图片资源一律判无效。 */
    public static boolean isUsableSourcePic(String raw) {
        if (TextUtils.isEmpty(raw)) return false;
        String s = raw.trim();
        if (s.startsWith("data:image")) return true;
        if (hasEmptyProxyImgParam(s)) return false;
        String u = s.split("@")[0].trim().toLowerCase(java.util.Locale.ROOT);
        if (u.isEmpty()) return false;
        if (u.endsWith(".mp4") || u.endsWith(".m3u8") || u.endsWith(".avi")
                || u.endsWith(".mkv") || u.endsWith(".txt") || u.endsWith(".json")) {
            return false;
        }
        return true;
    }

    /** 与 {@code ImgUtil.isInvalidImageUrl} 同口径（proxy:// 或 /proxy? 且 img= 为空）。 */
    private static boolean hasEmptyProxyImgParam(String url) {
        if (!url.startsWith("proxy://") && !url.contains("/proxy?")) return false;
        int queryIndex = url.indexOf('?');
        String query = queryIndex >= 0 ? url.substring(queryIndex + 1) : url.substring("proxy://".length());
        String[] pairs = query.split("&");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (eq >= 0 && "img".equals(pair.substring(0, eq))
                    && TextUtils.isEmpty(pair.substring(eq + 1))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 卡片海报：{@code poster → backdrop → 有效 sourcePic → 文字占位}，统一 {@code FIT_CENTER}。
     * 调用方传入的 posterPath / backdropPath 既可为 TMDB 相对路径，也可为已拼好的完整 URL。
     */
    public static Result resolve(String posterPath, String backdropPath, String sourcePic) {
        String p = normalizePath(posterPath);
        if (!TextUtils.isEmpty(p)) return new Result(p, ImageView.ScaleType.FIT_CENTER, false);
        String b = normalizePath(backdropPath);
        if (!TextUtils.isEmpty(b)) return new Result(b, ImageView.ScaleType.FIT_CENTER, false);
        String s = normalizePath(sourcePic);
        if (isUsableSourcePic(s)) return new Result(s, ImageView.ScaleType.FIT_CENTER, true);
        return new Result("", ImageView.ScaleType.FIT_CENTER, false);
    }

    /**
     * 详情大图：竖版 {@code posterHd} 优先（{@code FIT_CENTER}），无 poster 时才用
     * {@code backdrop}（{@code CENTER_CROP}），最后才尝试源站 pic（详情 16:9 槽允许横图，
     * 不作 2:3 卡片槽的宽高比拒绝）。
     */
    public static Result resolveDetail(String posterHd, String poster, String backdrop, String sourcePic) {
        String p = normalizePath(!TextUtils.isEmpty(posterHd) ? posterHd : poster);
        if (!TextUtils.isEmpty(p)) return new Result(p, ImageView.ScaleType.FIT_CENTER, false);
        String b = normalizePath(backdrop);
        if (!TextUtils.isEmpty(b)) return new Result(b, ImageView.ScaleType.CENTER_CROP, false);
        String s = normalizePath(sourcePic);
        if (isUsableSourcePic(s)) return new Result(s, ImageView.ScaleType.FIT_CENTER, true);
        return new Result("", ImageView.ScaleType.FIT_CENTER, false);
    }

    /** 卡片便捷加载：按 {@link Result#sourcePic} 选用带宽高比校验的源站加载入口。 */
    public static Result loadCard(String posterPath, String backdropPath, String sourcePic,
                                  ImageView view, int radius, int w, int h, String label) {
        Result r = resolve(posterPath, backdropPath, sourcePic);
        if (r.sourcePic) {
            ImgUtil.loadSourcePic(r.url, view, radius, w, h, label, r.scaleType);
        } else {
            ImgUtil.load(r.url, view, radius, w, h, label, r.scaleType);
        }
        return r;
    }
}
