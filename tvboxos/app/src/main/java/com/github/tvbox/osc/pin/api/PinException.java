package com.github.tvbox.osc.pin.api;

/**
 * 片库 / TMDB 请求异常。
 * {@link #retryable} 标记该错误是否值得指数退避重试（400/401/403/404 不重试）。
 */
public class PinException extends Exception {

    public final boolean retryable;
    public final int httpCode;
    /** true = 请求被主动取消（代际作废 / 超时），不得写失败负缓存、不得误报错误。 */
    public final boolean canceled;

    public PinException(String message) {
        this(message, false, 0);
    }

    public PinException(String message, boolean retryable, int httpCode) {
        this(message, null, retryable, httpCode, false);
    }

    public PinException(String message, Throwable cause, boolean retryable) {
        this(message, cause, retryable, 0, false);
    }

    private PinException(String message, Throwable cause, boolean retryable,
                         int httpCode, boolean canceled) {
        super(message, cause);
        this.retryable = retryable;
        this.httpCode = httpCode;
        this.canceled = canceled;
    }

    /** 主动取消异常：不可重试、不写负缓存。 */
    public static PinException canceled() {
        return new PinException("请求已取消", null, false, 0, true);
    }
}
