package com.calpano.uniapi.model.core;
import org.jspecify.annotations.Nullable;

/**
 * A read-only, URI-addressed data source exposed by the API; MCP-native ({@code resources/list},
 * {@code resources/read}). Maps to a {@code GET /resources/{uri}} endpoint in REST and a
 * {@code mycli resources get} subcommand in CLI.
 */
public interface Resource {
    String name();
    @Nullable String description();
    /** Fixed URI, e.g. file:///home/alice/notes.txt */
    @Nullable String uri();
    /** URI template with {variable} placeholders, e.g. file:///{path} */
    @Nullable String uriTemplate();
    @Nullable String mimeType();
}
