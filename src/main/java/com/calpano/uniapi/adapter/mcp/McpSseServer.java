package com.calpano.uniapi.adapter.mcp;

import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.executor.IExecutor;
import io.javalin.Javalin;
import io.javalin.http.sse.SseClient;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class McpSseServer {

    private final McpHandler handler;
    private final ConcurrentHashMap<String, SseClient> sessions = new ConcurrentHashMap<>();
    /** Session id → its protocol version. */
    private final ConcurrentHashMap<String, McpSession> versions = new ConcurrentHashMap<>();
    private Javalin app;
    private final com.calpano.uniapi.adapter.CrossSiteGuard guard = new com.calpano.uniapi.adapter.CrossSiteGuard();

    public McpSseServer(IExecutor executor) {
        this.handler = new McpHandler(executor);
    }

    /** Origins of web pages that may call this server besides the loopback ones and its own; see {@code CrossSiteGuard}. */
    public McpSseServer allowedOrigins(String... origins) {
        guard.allowedOrigins(origins);
        return this;
    }

    /**
     * <b>Only</b> these host names, besides this machine's own names and the loopback names: restrictive, so that IP
     * addresses (a phone on the LAN by {@code http://192.168.1.20:8080}) and names without a dot (a container's service
     * name) are refused once one is given; {@code allowedHosts("localhost")} keeps a server on {@code 0.0.0.0} to
     * loopback names; {@code "*"} answers any. To add a name and refuse nothing else (a reverse proxy's domain,
     * {@code mybox.fritz.box}), use {@link #alsoAllowedHosts(String...)}. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard#allowedHosts}. Decided 2026-12-11 (round-9 feedback; round 10:
     * dotted names on every interface; round 11: "only").
     */
    public McpSseServer allowedHosts(String... hosts) {
        guard.allowedHosts(hosts);
        return this;
    }

    /**
     * Host names this server is answered by <b>as well</b>: a reverse proxy's domain, {@code mybox.fritz.box},
     * {@code svc.ns}; additive, so that everything answered without it still is (IP addresses, names without a dot
     * from the network, this machine's own names). What every {@code FORBIDDEN_HOST} message advises. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard#alsoAllowedHosts}. Decided 2026-12-11 (round-11 feedback).
     */
    public McpSseServer alsoAllowedHosts(String... hosts) {
        guard.alsoAllowedHosts(hosts);
        return this;
    }

    /**
     * Names that are this machine as much as {@code localhost}, beyond {@code host.docker.internal} and the other
     * names container runtimes give it ({@code CrossSiteGuard.HOST_MACHINE_NAMES}): answered on every request, without
     * holding any other request to a list as {@link #allowedHosts} does. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard#allowedLoopbackHosts}. Decided 2026-12-11 (round-10 feedback).
     */
    public McpSseServer allowedLoopbackHosts(String... names) {
        guard.allowedLoopbackHosts(names);
        return this;
    }

    /**
     * The guard of this server's requests ({@link #allowedOrigins}, {@link #allowedHosts}, {@link #alsoAllowedHosts}),
     * for what the servers do not delegate: {@code guard().hostHint(..)}, {@code guard().machineNames(..)}. Decided
     * 2026-12-11 (round-11 feedback).
     */
    public com.calpano.uniapi.adapter.CrossSiteGuard guard() {
        return guard;
    }

    /**
     * Starts bound to the loopback interface, {@code 127.0.0.1}, as the MCP specification advises for a local server;
     * until 2.1.0 every interface. See {@link #start(String, int)} and {@link com.calpano.uniapi.adapter.Hosts}.
     */
    public McpSseServer start(int port) {
        return start(null, port);
    }

    /**
     * Starts bound to {@code host}; to {@code 127.0.0.1} when it is null, so that only this machine reaches it.
     * {@code "0.0.0.0"} ({@code Hosts.ALL_INTERFACES}) binds every interface, and logs a warning that the server is
     * reachable from other machines.
     */
    public McpSseServer start(@Nullable String host, int port) {
        app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;
            // Jetty's refusals before any route (a Host with a quote) as JSON, not HTML (round-13 feedback)
            config.jetty.modifyServer(server -> server.setErrorHandler(
                    com.calpano.uniapi.adapter.rest.UniApiRestServer.JsonErrorHandler.jsonRpc()));

            // a page of another site, a rebound DNS name, a message that is not JSON: refused before anything runs
            // (decided 2026-12-11, round-9 feedback)
            config.routes.before(ctx -> {
                com.calpano.uniapi.model.core.OperationError refused = guard.check(ctx.header("Host"),
                        ctx.header("Origin"), com.calpano.uniapi.adapter.CrossSiteGuard.isLoopbackAddress(ctx.req().getLocalAddr()),
                        ctx.req().getLocalPort());
                if (refused == null && ctx.method() == io.javalin.http.HandlerType.POST)
                    refused = com.calpano.uniapi.adapter.CrossSiteGuard.jsonBody(ctx.header("Content-Type"), ctx.bodyAsBytes().length > 0);
                if (refused != null) {
                    McpStreamableServer.rpcError(ctx, refused.resolvedHttpStatus(),
                            refused.resolvedHttpStatus() == 415 ? -32600 : -32000, refused.message(),
                            McpStreamableServer.idOf(ctx), refused.code());
                    ctx.skipRemainingHandlers();
                }
            });

            config.routes.sse("/mcp/sse", sseClient -> {
                String sessionId = UUID.randomUUID().toString();
                sessions.put(sessionId, sseClient);
                versions.put(sessionId, new McpSession());
                sseClient.sendEvent("endpoint", "/mcp/message?sessionId=" + sessionId);
                sseClient.onClose(() -> {
                    sessions.remove(sessionId);
                    versions.remove(sessionId);
                });
                while (!sseClient.terminated()) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            });

            config.routes.post("/mcp/message", ctx -> {
                String sessionId = ctx.queryParam("sessionId");
                SseClient sseClient = sessionId != null ? sessions.get(sessionId) : null;
                if (sseClient == null) {
                    // a JSON-RPC error that answers the request's id (round-9 feedback; was plain text)
                    McpStreamableServer.rpcError(ctx, 404, -32001, "Unknown or ended session; open a new one at "
                            + "GET /mcp/sse", McpStreamableServer.idOf(ctx), null);
                    return;
                }
                // decoded strictly: invalid UTF-8 is a parse error (round-29 feedback)
                String response = handler.handle(ctx.bodyAsBytes(), com.calpano.uniapi.adapter.BodyText.charsetOf(
                        ctx.header("Content-Type")), versions.computeIfAbsent(sessionId, k -> new McpSession()));
                if (response != null) {
                    sseClient.sendEvent("message", response);
                }
                ctx.status(202);
            });
        });

        app.start(com.calpano.uniapi.adapter.Hosts.bind(host, "The MCP SSE server", port), port);
        return this;
    }

    public int port() {
        return app.port();
    }

    public void stop() {
        app.stop();
    }
}
