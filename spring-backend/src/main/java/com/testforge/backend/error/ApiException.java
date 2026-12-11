package com.testforge.backend.error;

import java.util.List;

/**
 * A failure that maps to a stable {@link ErrorCode}. The message is safe to show to users:
 * it must not contain provider error text, stack traces, document text, or secrets.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final List<String> allowedHosts;

    public ApiException(ErrorCode code, String message) {
        this(code, message, List.of());
    }

    public ApiException(ErrorCode code, String message, List<String> allowedHosts) {
        super(message);
        this.code = code;
        this.allowedHosts = List.copyOf(allowedHosts);
    }

    public ErrorCode code() {
        return code;
    }

    public List<String> allowedHosts() {
        return allowedHosts;
    }
}
