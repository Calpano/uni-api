package com.calpano.uniapi.model.core;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.param.Parameter;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A single callable unit of the API: typed inputs ({@link com.calpano.uniapi.model.param.Parameter}s),
 * an optional typed output ({@link OperationResult}), and possible failures ({@link OperationError}s).
 * Maps to a REST endpoint, a CLI command, and an MCP tool — all from one definition.
 */
public interface Operation {
    String name();
    @Nullable String description();
    List<Parameter> params();
    @Nullable OperationResult result();
    List<OperationError> errors();
    /** Per-operation auth override; supersedes the API-level default. */
    @Nullable AuthScheme auth();
    /** REST HTTP verb. Defaults to POST when absent. GET signals safe/idempotent. */
    @Nullable HttpMethod httpMethod();
    /**
     * REST path template such as {@code /orders/{orderId}}, relative to the API's servers. Its
     * variables are the operation's path parameters. Absent, it is derived from the name; see
     * {@link com.calpano.uniapi.model.HttpPaths#pathOf}.
     */
    @Nullable String path();
    /** REST webhooks. No CLI or MCP equivalent. */
    List<Callback> callbacks();

    /** Whether callers should stop using this operation (OpenAPI {@code deprecated}). It still works. */
    boolean deprecated();
}
