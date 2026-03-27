package com.calpano.uniapi.adapter.mcp;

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

    public McpSseServer start(int port) {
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

        app.start(port);
        return this;
    }

    public int port() {
        return app.port();
    }

    public void stop() {
        app.stop();
    }
}
