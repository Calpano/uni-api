package com.calpano.uniapi.adapter.mcp;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * The state of one MCP connection: the protocol version it negotiated in {@code initialize}. stdio has one;
 * Streamable HTTP has one per {@code Mcp-Session-Id}, and the {@code MCP-Protocol-Version} header of a
 * request overrides it; the SSE transport has one per SSE stream.
 *
 * <p>uni-api speaks {@value #V2025_06_18}, {@value #V2025_03_26} and {@value #V2024_11_05}. What changes for
 * tools: from {@value #V2025_06_18} on, a tool whose result is an object has an {@code outputSchema}, and its
 * results carry {@code structuredContent} next to the text. See {@code doc/features/argument-validation.adoc}.
 */
public final class McpSession {

    public static final String V2024_11_05 = "2024-11-05";
    public static final String V2025_03_26 = "2025-03-26";
    public static final String V2025_06_18 = "2025-06-18";
    /** The versions uni-api speaks, the latest first. */
    public static final List<String> SUPPORTED_VERSIONS = List.of(V2025_06_18, V2025_03_26, V2024_11_05);
    /** What uni-api answers a client that asks for a version it does not speak. */
    public static final String LATEST = V2025_06_18;

    private volatile String protocolVersion;

    /** A session before {@code initialize}: on {@code protocolVersion}, until one is negotiated. */
    public McpSession(String protocolVersion) {
        this.protocolVersion = protocolVersion;
    }

    /** A session that has not negotiated: assumed to speak {@value #V2024_11_05}, the oldest. */
    public McpSession() {
        this(V2024_11_05);
    }

    public String protocolVersion() {
        return protocolVersion;
    }

    /**
     * Agrees on a version, as the specification's lifecycle says: the one the client asks for, if uni-api
     * speaks it, else the latest uni-api speaks.
     */
    public String negotiate(@Nullable String requested) {
        protocolVersion = negotiated(requested);
        return protocolVersion;
    }

    /** The version uni-api answers to a request for {@code requested}. */
    public static String negotiated(@Nullable String requested) {
        return requested != null && SUPPORTED_VERSIONS.contains(requested) ? requested : LATEST;
    }

    /** Whether this session's version is {@code version} or later. */
    public boolean atLeast(String version) {
        return protocolVersion.compareTo(version) >= 0;
    }
}
