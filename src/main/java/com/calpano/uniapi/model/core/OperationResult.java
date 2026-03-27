package com.calpano.uniapi.model.core;
import com.calpano.uniapi.model.param.ParameterType;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Describes what a successful {@link Operation} returns: a {@link com.calpano.uniapi.model.param.ParameterType},
 * a default content type, an optional content-negotiation list ({@link #acceptableContentTypes()}), and
 * a streaming flag that switches REST to SSE/chunked and CLI to NDJSON stdout.
 */
public interface OperationResult {
    ParameterType type();
    @Nullable String contentType();
    /** Non-empty enables content negotiation: REST uses Accept header, CLI generates --format flag. */
    List<String> acceptableContentTypes();
    boolean streaming();
}
