package com.calpano.uniapi.demo;

import com.calpano.uniapi.adapter.mcp.McpSseServer;

/**
 * Starts the kitchen-sink demo via the legacy MCP SSE transport on port 8081.
 *
 * <pre>
 *   java -cp target/uniapi-1.1.0-SNAPSHOT.jar com.calpano.uniapi.demo.McpSseDemo
 * </pre>
 *
 * SSE stream: {@code GET  http://localhost:8081/mcp/sse}<br>
 * Messages:   {@code POST http://localhost:8081/mcp/message?sessionId=&lt;uuid&gt;}
 */
public class McpSseDemo {
    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8081;
        McpSseServer server = new McpSseServer(new KitchenSinkExecutor()).start(port);
        System.out.println("MCP SSE demo listening on http://localhost:" + server.port());
        System.out.println("  SSE stream : GET  http://localhost:" + server.port() + "/mcp/sse");
        System.out.println("  Messages   : POST http://localhost:" + server.port() + "/mcp/message?sessionId=<uuid>");
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
    }
}
