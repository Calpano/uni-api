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
    private Javalin app;

    public McpSseServer(IExecutor executor) {
        this.handler = new McpHandler(executor);
    }

    /** Starts bound to every interface; see {@link #start(String, int)} to bind one. */
    public McpSseServer start(int port) {
        return start(null, port);
    }

    /**
     * Starts bound to {@code host}, or to every interface when it is null. A local MCP server should
     * bind {@code "127.0.0.1"}, as the MCP specification advises, so that only this machine reaches it.
     */
    public McpSseServer start(@Nullable String host, int port) {
        app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;

            config.routes.sse("/mcp/sse", sseClient -> {
                String sessionId = UUID.randomUUID().toString();
                sessions.put(sessionId, sseClient);
                sseClient.sendEvent("endpoint", "/mcp/message?sessionId=" + sessionId);
                sseClient.onClose(() -> sessions.remove(sessionId));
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
                    ctx.status(404);
                    ctx.result("Session not found");
                    return;
                }
                String body = ctx.body();
                String response = handler.handle(body);
                if (response != null) {
                    sseClient.sendEvent("message", response);
                }
                ctx.status(202);
            });
        });

        if (host == null) app.start(port);
        else app.start(host, port);
        return this;
    }

    public int port() {
        return app.port();
    }

    public void stop() {
        app.stop();
    }
}
