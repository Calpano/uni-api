package com.calpano.uniapi.model.core;
/**
 * Semantic error category that provides transport-default codes when an {@link OperationError} has no explicit
 * {@code httpStatus} or {@code exitCode}; consumed by {@link OperationError#resolvedHttpStatus()} and
 * {@link OperationError#resolvedExitCode()}.
 */
public enum ErrorCategory {
    CLIENT_INPUT(400, 2), NOT_FOUND(404, 1), UNAUTHORIZED(401, 1),
    FORBIDDEN(403, 1), CONFLICT(409, 1), UNPROCESSABLE(422, 2),
    RATE_LIMITED(429, 1), SERVER_ERROR(500, 1), NOT_IMPLEMENTED(501, 1),
    SERVICE_UNAVAILABLE(503, 1);
    private final int defaultHttpStatus;
    private final int defaultExitCode;
    ErrorCategory(int h, int e) { this.defaultHttpStatus = h; this.defaultExitCode = e; }
    public int defaultHttpStatus() { return defaultHttpStatus; }
    public int defaultExitCode()   { return defaultExitCode; }
}
