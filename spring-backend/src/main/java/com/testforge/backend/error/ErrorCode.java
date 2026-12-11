package com.testforge.backend.error;

/**
 * Stable error codes returned to clients (contracts/backend-api.yaml: ErrorResponse.code, FR-031).
 * Each code has one HTTP status. Messages never carry provider text or stack traces.
 */
public enum ErrorCode {
    INVALID_REQUEST(400),
    UNSUPPORTED_FILE(400),
    EMPTY_DOCUMENT(400),
    FILE_TOO_LARGE(413),
    NO_EXTRACTABLE_TEXT(400),
    KB_MODEL_MISMATCH(409),
    EMBEDDING_UNAVAILABLE(502),
    HOST_NOT_ALLOWED(403),
    VALIDATION_FAILED(422),
    KEY_MISSING(503),
    MODEL_UNAVAILABLE(503),
    RUN_TIMEOUT(504),
    TOOLCHAIN_MISSING(503),
    INTERNAL_ERROR(500);

    private final int httpStatus;

    ErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
