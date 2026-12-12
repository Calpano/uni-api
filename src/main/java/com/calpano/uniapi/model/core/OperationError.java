package com.calpano.uniapi.model.core;
import org.jspecify.annotations.Nullable;

/**
 * A possible failure outcome for an {@link Operation}, with transport-native codes resolved by
 * {@link #resolvedHttpStatus()} and {@link #resolvedExitCode()}: explicit field → {@link ErrorCategory}
 * default → the {@link com.calpano.uniapi.model.StandardErrors standard error} of the same code, if it is
 * one → hard fallback (500 / 1). So an unresolved {@code StandardErrors.badArgument("…")} answers 400 and
 * exits 2 even where nobody called {@link ApiDefinition#resolveError}.
 */
public interface OperationError {
    String code();
    String message();
    @Nullable Integer httpStatus();
    @Nullable Integer exitCode();
    @Nullable ErrorCategory category();

    default int resolvedHttpStatus() {
        if (httpStatus() != null) return httpStatus();
        if (category() != null) return category().defaultHttpStatus();
        OperationError standard = com.calpano.uniapi.model.StandardErrors.byCode(code());
        return standard != null && standard != this ? standard.resolvedHttpStatus() : 500;
    }
    default int resolvedExitCode() {
        if (exitCode() != null) return exitCode();
        if (category() != null) return category().defaultExitCode();
        OperationError standard = com.calpano.uniapi.model.StandardErrors.byCode(code());
        return standard != null && standard != this ? standard.resolvedExitCode() : 1;
    }
}
