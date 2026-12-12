package com.calpano.uniapi.adapter.mcp;

import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.adapter.CrossSiteGuard;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.OperationError;
import io.javalin.Javalin;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import com.fasterxml.jackson.databind.node.ObjectNode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP's Streamable HTTP transport (2025-03-26 and later) on {@code POST /mcp}. {@code initialize} starts a
 * session, named in the {@code Mcp-Session-Id} header, whose negotiated protocol version later requests
 * use; a request's {@code MCP-Protocol-Version} header (2025-06-18) names its version, and an unsupported
 * one is answered 400. A request without either is taken as 2025-03-26, as the specification says.
 * {@code DELETE /mcp} ends a session.
 *
 * <p>Sessions as the specification's "Session Management" says (decided 2026-12-11, round-8 feedback): the server
 * assigns the id on {@code initialize}, a random UUID, and ignores one the client sends with it; a request that names
 * a session the server does not know, or has ended, is {@code 404}, so the client initialises again; {@code DELETE}
 * without the header is {@code 400}, with an unknown one {@code 404}. A request without the header is served without
 * a session: uni-api's sessions hold only the protocol version, so it does not require one (the specification's
 * {@code 400} is for servers that do). {@link #routes(JavalinConfig, String)} mounts the same on a Javalin of the
 * caller's, such as a {@code UniApiRestServer}'s ({@code UniApiRestServer.mcp("/mcp")}).
 *
 * <p>Requests from web pages of other sites, by a rebound DNS name, or with a body that is not
 * {@code application/json} are refused before anything runs, as the specification asks
 * ({@link CrossSiteGuard}, {@link #allowedOrigins(String...)}, {@link #allowedHosts(String...)}; decided 2026-12-11,
 * round-9 feedback). An error the transport answers itself (an unknown session, an unsupported version, a refusal)
 * carries the request's JSON-RPC {@code id} where it can be read.
 */
public class McpStreamableServer {

    private final McpHandler handler;
    /** Session id → the protocol version its {@code initialize} negotiated. */
    private final Map<String, McpSession> sessions = new ConcurrentHashMap<>();
    private Javalin app;
    private CrossSiteGuard guard = new CrossSiteGuard();

    public McpStreamableServer(IExecutor executor) {
        this.handler = new McpHandler(executor);
    }

    /**
     * Origins of web pages that may call this server besides the loopback ones and its own ({@link CrossSiteGuard}):
     * {@code "https://app.example.com"}, or {@code "*"} for any. Decided 2026-12-11 (round-9 feedback).
     */
    public McpStreamableServer allowedOrigins(String... origins) {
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
    public McpStreamableServer allowedHosts(String... hosts) {
        guard.allowedHosts(hosts);
        return this;
    }

    /**
     * Host names this server is answered by <b>as well</b>: a reverse proxy's domain, {@code mybox.fritz.box},
     * {@code svc.ns}; additive, so that everything answered without it still is (IP addresses, names without a dot
     * from the network, this machine's own names). What every {@code FORBIDDEN_HOST} message advises. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard#alsoAllowedHosts}. Decided 2026-12-11 (round-11 feedback).
     */
    public McpStreamableServer alsoAllowedHosts(String... hosts) {
        guard.alsoAllowedHosts(hosts);
        return this;
    }

    /**
     * Names that are this machine as much as {@code localhost}, beyond {@code host.docker.internal} and the other
     * names container runtimes give it ({@code CrossSiteGuard.HOST_MACHINE_NAMES}): answered on every request, without
     * holding any other request to a list as {@link #allowedHosts} does. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard#allowedLoopbackHosts}. Decided 2026-12-11 (round-10 feedback).
     */
    public McpStreamableServer allowedLoopbackHosts(String... names) {
        guard.allowedLoopbackHosts(names);
        return this;
    }

    /** The guard of this server's requests; {@code UniApiRestServer.mcp(..)} shares its own. */
    public CrossSiteGuard guard() {
        return guard;
    }

    /** Uses {@code guard} for this server's requests, as a {@code UniApiRestServer} that mounts it shares its own. */
    public McpStreamableServer guard(CrossSiteGuard guard) {
        this.guard = guard;
        return this;
    }

    /**
     * Starts bound to the loopback interface, {@code 127.0.0.1}, as the MCP specification advises for a local server;
     * until 2.1.0 every interface. See {@link #start(String, int)} and {@link com.calpano.uniapi.adapter.Hosts}.
     */
    public McpStreamableServer start(int port) {
        return start(null, port);
    }

    /**
     * Starts bound to {@code host}; to {@code 127.0.0.1} when it is null, so that only this machine reaches it.
     * {@code "0.0.0.0"} ({@code Hosts.ALL_INTERFACES}) binds every interface, and logs a warning that the server is
     * reachable from other machines.
     */
    public McpStreamableServer start(@Nullable String host, int port) {
        app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;
            // Jetty's refusals before any route (a Host with a quote) as JSON, not HTML (round-13 feedback)
            config.jetty.modifyServer(server -> server.setErrorHandler(
                    com.calpano.uniapi.adapter.rest.UniApiRestServer.JsonErrorHandler.jsonRpc()));
            routes(config, PATH);
        });
        app.start(com.calpano.uniapi.adapter.Hosts.bind(host, "The MCP server", port), port);
        return this;
    }

    /** Where {@link #start(String, int)} serves MCP. */
    public static final String PATH = "/mcp";

    /**
     * Mounts this server's routes at {@code path} on a Javalin of the caller's, as {@link #start(String, int)} serves
     * them at {@code /mcp}: {@code POST} with sessions and the {@code MCP-Protocol-Version} header, {@code 202} for a
     * notification, {@code DELETE} to end a session, and {@code 405} for {@code GET}. A REST server and MCP then share
     * one port: {@code new UniApiRestServer(executor).mcp("/mcp")}, or for a Javalin of one's own
     * {@code Javalin.create(config -> mcp.routes(config, "/mcp"))}. Call it while the Javalin is configured; this
     * server's {@link #port()} and {@link #stop()} are then the Javalin's business. Decided 2026-12-11 (round-7
     * feedback).
     *
     * @return this server, whose sessions the routes keep
     */
    public McpStreamableServer routes(JavalinConfig config, String path) {
        // before any route of the path: a page of another site, a rebound DNS name, a body that is not JSON (round-9)
        config.routes.before(path, ctx -> {
            OperationError refused = guard.check(ctx.header("Host"), ctx.header("Origin"),
                    CrossSiteGuard.isLoopbackAddress(ctx.req().getLocalAddr()), ctx.req().getLocalPort());
            if (refused == null && ctx.method() == io.javalin.http.HandlerType.POST)
                refused = CrossSiteGuard.jsonBody(ctx.header("Content-Type"), ctx.bodyAsBytes().length > 0);
            if (refused != null) {
                rpcError(ctx, refused.resolvedHttpStatus(), refused.resolvedHttpStatus() == 415 ? -32600 : -32000,
                        refused.message(), idOf(ctx), refused.code());
                ctx.skipRemainingHandlers();
            }
        });
        config.routes.post(path, this::post);

        // no server-initiated stream: MCP's Streamable HTTP says to answer GET with 405, which a client reads as
        // "no SSE stream here"; a JSON-RPC error body, since MCP clients read only the status; a small HTML page for
        // a browser (Accept with text/html and no JSON), as uni-api's other paths answer one (round-7 feedback)
        config.routes.get(path, ctx -> {
            ctx.status(405);
            ctx.header("Allow", "POST, DELETE");
            String message = "GET is not allowed on " + path + "; this server offers no event stream, use POST";
            String accept = ctx.header("Accept") == null ? "" : ctx.header("Accept").toLowerCase(java.util.Locale.ROOT);
            if (accept.contains("text/html") && !accept.contains("json")) {
                ctx.contentType("text/html; charset=utf-8");
                ctx.result("<!DOCTYPE html><html><head><title>405 Method Not Allowed</title></head><body>"
                        + "<h1>405 Method Not Allowed</h1><p>" + message.replace("&", "&amp;").replace("<", "&lt;")
                        .replace(">", "&gt;") + ". This is an MCP endpoint, for an MCP client.</p></body></html>");
                return;
            }
            ctx.contentType("application/json; charset=utf-8");
            ObjectNode error = JSON.createObjectNode();
            error.put("jsonrpc", "2.0");
            error.putNull("id");
            error.putObject("error").put("code", -32000).put("message", message);
            ctx.result(error.toString());
        });

        // the client ends its session: 200 for one this server knows, 404 for one it does not (or no longer) know, as
        // for any request that names it; 400 without the header, since there is nothing to end (round-8 feedback)
        config.routes.delete(path, ctx -> {
            String sessionHeader = ctx.header("Mcp-Session-Id");
            if (sessionHeader == null) {
                rpcError(ctx, 400, -32600, "DELETE needs the Mcp-Session-Id header of the session to end", null, null);
                return;
            }
            if (sessions.remove(sessionHeader) == null) {
                unknownSession(ctx);
                return;
            }
            ctx.status(200);
        });
        return this;
    }

    private void post(Context ctx) {
        String body;
        try {
            body = com.calpano.uniapi.adapter.BodyText.of(ctx);
        } catch (com.calpano.uniapi.adapter.BodyText.Undecodable e) {
            // {"q":"caf\xe9"}: refused as such, no session started, nothing run (round-29 feedback)
            ctx.contentType("application/json; charset=utf-8");
            ctx.result(handler.handle(ctx.bodyAsBytes(), com.calpano.uniapi.adapter.BodyText.charsetOf(
                    ctx.header("Content-Type")), new McpSession()));
            return;
        }
        boolean isInit = isInitialize(body);
        String sessionHeader = ctx.header("Mcp-Session-Id");
        String versionHeader = ctx.header("MCP-Protocol-Version");
        if (versionHeader != null && !McpSession.SUPPORTED_VERSIONS.contains(versionHeader.strip())) {
            // the specification: an invalid or unsupported version is 400 Bad Request
            rpcError(ctx, 400, -32600, "Unsupported MCP-Protocol-Version: "
                    + versionHeader.strip().replaceAll("[^\\w.-]", "?") + "; supported: "
                    + String.join(", ", McpSession.SUPPORTED_VERSIONS), idOf(ctx), null);
            return;
        }
        McpSession session;
        String newSessionId = null;
        if (isInit) {
            // the server names the session, never the client: a client-supplied Mcp-Session-Id on initialize is
            // ignored (adopting it would let a third party fix the id a client then uses: session fixation), and a
            // session it names is left as it is (round-8 feedback)
            newSessionId = UUID.randomUUID().toString();
            session = new McpSession();
            sessions.put(newSessionId, session);
        } else {
            McpSession known = sessionHeader != null ? sessions.get(sessionHeader) : null;
            // a session this server does not know, or no longer: 404, so that the client starts a new one with
            // initialize, as the specification says; never a fresh session under the old id (round-8 feedback)
            if (sessionHeader != null && known == null) {
                unknownSession(ctx);
                return;
            }
            // the header names the version of this request; without it and without a session,
            // the specification says to assume 2025-03-26
            String version = versionHeader != null ? versionHeader.strip()
                    : known != null ? known.protocolVersion() : McpSession.V2025_03_26;
            session = new McpSession(version);
        }

        String response = handler.handle(body, session);
        if (response == null) {
            ctx.status(202);   // a notification: accepted, no answer, as MCP's streamable HTTP says
            return;
        }
        if (newSessionId != null) ctx.header("Mcp-Session-Id", newSessionId);

        String accept = ctx.header("Accept");
        if (accept != null && accept.contains("text/event-stream")) {
            // SSE is UTF-8; without the charset Jetty wrote ISO-8859-1, "J\xf6rg ?" (decided 2026-12-12, round-30 feedback)
            ctx.contentType("text/event-stream; charset=utf-8");
            ctx.header("Cache-Control", "no-cache");
            ctx.result("event: message\ndata: " + response + "\n\n");
        } else {
            ctx.contentType("application/json; charset=utf-8");
            ctx.result(response);
        }
    }

    /** {@code 404} for a request that names a session this server does not know: the client re-initialises. */
    private static void unknownSession(Context ctx) {
        rpcError(ctx, 404, -32001, "Unknown or ended session; start a new one with initialize, without Mcp-Session-Id",
                idOf(ctx), null);
    }

    /**
     * A JSON-RPC error with an HTTP status, answering {@code id}: the request's where it can be read
     * ({@link #idOf(Context)}), else null. {@code uniapiCode}, where given, goes into the error's {@code data} as
     * {@code {"code": "FORBIDDEN_ORIGIN"}}.
     */
    static void rpcError(Context ctx, int status, int code, String message, @Nullable JsonNode id,
                         @Nullable String uniapiCode) {
        ctx.status(status);
        ctx.contentType("application/json; charset=utf-8");
        ObjectNode error = JSON.createObjectNode();
        error.put("jsonrpc", "2.0");
        if (id != null) error.set("id", id);
        else error.putNull("id");
        ObjectNode e = error.putObject("error").put("code", code).put("message", message);
        if (uniapiCode != null) e.putObject("data").put("code", uniapiCode);
        ctx.result(error.toString());
    }

    /**
     * The id of the JSON-RPC request in the body, for an error the transport answers before the request is handled
     * (an unknown session, an unsupported protocol version, a refused origin): the request's own, so that the client
     * can match the answer; null for a notification, a batch, a body that does not parse, or no body. Decided
     * 2026-12-11 (round-9 feedback); before, always null.
     */
    static @Nullable JsonNode idOf(Context ctx) {
        String body;
        try {
            body = ctx.body();
        } catch (RuntimeException unreadable) {
            return null;
        }
        if (body == null || body.isBlank()) return null;
        try {
            JsonNode node = JSON.readTree(body);
            if (node == null || !node.isObject()) return null;
            JsonNode id = node.get("id");
            return id == null || id.isNull() || !(id.isTextual() || id.isNumber()) ? null : id;
        } catch (Exception notJson) {
            return null;
        }
    }

    /** Whether the message is an {@code initialize} request (also as the first of a batch). */
    private static boolean isInitialize(String body) {
        try {
            JsonNode node = JSON.readTree(body);
            if (node != null && node.isArray() && !node.isEmpty()) node = node.get(0);
            return node != null && "initialize".equals(node.path("method").asText());
        } catch (Exception notJson) {
            return false;
        }
    }

    /** One value: a body that goes on after it is no request whose id or method can be told (round-25 feedback). */
    private static final ObjectMapper JSON = com.calpano.uniapi.validation.JsonText.ONE_VALUE;

    /** The port {@link #start(String, int)} got; not for routes mounted with {@link #routes(JavalinConfig, String)}. */
    public int port() {
        if (app == null) throw new IllegalStateException("Not started: its routes are mounted on another server");
        return app.port();
    }

    public void stop() {
        if (app != null) app.stop();
    }
}
