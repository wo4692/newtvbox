package com.github.tvbox.osc.pin.api;

/**
 * 片库 / TMDB 请求异常。
 * {@link #retryable} 标记该错误是否值得指数退避重试（400/401/403/404 不重试）。
 */
public class PinException extends Exception {

    public final boolean retryable;
    public final int httpCode;

    public PinException(String message) {
        this(message, false, 0);
    }

    public PinException(String message, boolean retryable, int httpCode) {
        super(message);
        this.retryable = retryable;
        this.httpCode = httpCode;
    }

    public PinException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
        this.httpCode = 0;
    }
}
