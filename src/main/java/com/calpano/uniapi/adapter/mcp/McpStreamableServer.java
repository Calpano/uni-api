package com.calpano.uniapi.adapter.mcp;

import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.executor.IExecutor;
import io.javalin.Javalin;

import java.util.UUID;

public class McpStreamableServer {

    private final McpHandler handler;
    private Javalin app;

    public McpStreamableServer(IExecutor executor) {
        this.handler = new McpHandler(executor);
    }

    /** Starts bound to every interface; see {@link #start(String, int)} to bind one. */
    public McpStreamableServer start(int port) {
        return start(null, port);
    }

    /**
     * Starts bound to {@code host}, or to every interface when it is null. A local MCP server should
     * bind {@code "127.0.0.1"}, as the MCP specification advises, so that only this machine reaches it.
     */
    public McpStreamableServer start(@Nullable String host, int port) {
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
