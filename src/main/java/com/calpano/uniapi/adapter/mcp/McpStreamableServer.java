package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.executor.IExecutor;
import io.javalin.Javalin;

import java.util.UUID;

public class McpStreamableServer {

    private final McpHandler handler;
    private Javalin app;

    public McpStreamableServer(IExecutor executor) {
        this.handler = new McpHandler(executor);
    }

    public McpStreamableServer start(int port) {
        app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;

            config.routes.post("/mcp", ctx -> {
                String body = ctx.body();
                String response = handler.handle(body);

                if (response == null) {
                    ctx.status(204);
                    return;
                }

                String sessionHeader = ctx.header("Mcp-Session-Id");
                boolean isInit = body.contains("\"initialize\"");
                if (isInit) {
                    String newSessionId = sessionHeader != null ? sessionHeader : UUID.randomUUID().toString();
                    ctx.header("Mcp-Session-Id", newSessionId);
                }

                String accept = ctx.header("Accept");
                if (accept != null && accept.contains("text/event-stream")) {
                    ctx.contentType("text/event-stream");
                    ctx.header("Cache-Control", "no-cache");
                    ctx.result("event: message\ndata: " + response + "\n\n");
                } else {
                    ctx.contentType("application/json");
                    ctx.result(response);
                }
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
