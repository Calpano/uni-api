package com.calpano.uniapi.demo;

import com.calpano.uniapi.adapter.mcp.McpStreamableServer;

/**
 * Starts the kitchen-sink demo via the MCP 2025 Streamable HTTP transport on port 8082.
 *
 * <pre>
 *   java -cp target/uniapi-1.1.0-SNAPSHOT.jar com.calpano.uniapi.demo.McpHttpDemo
 * </pre>
 *
 * Single endpoint: {@code POST http://localhost:8082/mcp}
 */
public class McpHttpDemo {
    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8082;
        McpStreamableServer server = new McpStreamableServer(new KitchenSinkExecutor()).start(port);
        System.out.println("MCP Streamable HTTP demo listening on http://localhost:" + server.port());
        System.out.println("  POST http://localhost:" + server.port() + "/mcp");
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
    }
}
