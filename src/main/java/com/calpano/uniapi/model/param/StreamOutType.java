package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;
/**
 * An output stream flowing out of the operation; maps to line-by-line NDJSON on stdout in CLI,
 * SSE or chunked transfer encoding in REST, and {@code notifications/progress} events plus a
 * final {@link com.calpano.uniapi.model.core.OperationResult} in MCP.
 */
public non-sealed interface StreamOutType extends BinaryType {
    @Override StreamOutType withDescription(@Nullable String description);
}
