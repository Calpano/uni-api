package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.core.ErrorCategory;
import com.calpano.uniapi.model.core.OperationError;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.OperationError}; default methods {@code resolvedHttpStatus()} and {@code resolvedExitCode()} are inherited from the interface. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#error(String, String)}. */
public record OperationErrorImpl(
    String code, String message,
    @Nullable Integer httpStatus, @Nullable Integer exitCode,
    @Nullable ErrorCategory category
) implements OperationError {}
