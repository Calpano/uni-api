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

    /**
     * What calling it does to the state it works on, as declared; null where it declares none. Read it through
     * {@link com.calpano.uniapi.model.Effects#of}, which falls back on the HTTP method.
     */
    default @Nullable Effect effect() { return null; }
    /**
     * Whether calling it twice has the effect of calling it once, as declared; null where it declares nothing. Read
     * it through {@link com.calpano.uniapi.model.Effects#idempotent}.
     */
    default @Nullable Boolean idempotent() { return null; }
    /**
     * The CLI's question before the operation runs, where it {@link com.calpano.uniapi.model.Effects#changesState
     * changes state}: {@code Delete the order {id}?}, each {@code {name}} the value given for that parameter. Null
     * for the generated question, {@code Do you want to run "order delete" with id "a"?}.
     */
    default @Nullable String confirmation() { return null; }

    /** Whether callers should stop using this operation (OpenAPI {@code deprecated}). It still works. */
    boolean deprecated();
    /** Names of API-wide parameters ({@link ApiDefinition#params()}) this operation does not take. */
    default List<String> withoutParams() { return List.of(); }
    /**
     * Codes of API-wide errors ({@link ApiDefinition#errors()}) this operation cannot raise; it neither
     * lists nor documents them; {@value #ALL_API_ERRORS} for all of them. Standard errors cannot be left out.
     */
    default List<String> withoutErrors() { return List.of(); }

    /** In {@link #withoutErrors()}: the operation leaves out every API-wide error. */
    String ALL_API_ERRORS = "*";

    /** Whether this operation leaves out the API-wide error of this code ({@link #withoutErrors()}). */
    default boolean leavesOut(String code) {
        return withoutErrors().contains(code) || withoutErrors().contains(ALL_API_ERRORS);
    }
}
