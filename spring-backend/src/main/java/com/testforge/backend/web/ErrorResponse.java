package com.testforge.backend.web;

import java.util.List;

/**
 * Error body returned to clients (contracts/backend-api.yaml: ErrorResponse, FR-031).
 * {@code allowedHosts} is set only for HOST_NOT_ALLOWED. Messages never contain provider text,
 * stack traces, or keys (C-30).
 */
public record ErrorResponse(String code, String message, List<String> allowedHosts) {

    public ErrorResponse {
        allowedHosts = allowedHosts == null ? null : List.copyOf(allowedHosts);
    }
}
