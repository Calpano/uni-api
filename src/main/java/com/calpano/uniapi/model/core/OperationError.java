package com.calpano.uniapi.model.core;
import org.jspecify.annotations.Nullable;

/**
 * A possible failure outcome for an {@link Operation}, with transport-native codes resolved by
 * {@link #resolvedHttpStatus()} and {@link #resolvedExitCode()}: explicit field → {@link ErrorCategory}
 * default → hard fallback (500 / 1).
 */
public interface OperationError {
    String code();
    String message();
    @Nullable Integer httpStatus();
    @Nullable Integer exitCode();
    @Nullable ErrorCategory category();

    default int resolvedHttpStatus() {
        if (httpStatus() != null) return httpStatus();
        return category() != null ? category().defaultHttpStatus() : 500;
    }
    default int resolvedExitCode() {
        if (exitCode() != null) return exitCode();
        return category() != null ? category().defaultExitCode() : 1;
    }
}
