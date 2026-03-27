package com.calpano.uniapi.demo;

import com.calpano.uniapi.adapter.mcp.McpStdioServer;

/**
 * Exposes the kitchen-sink demo via MCP stdio transport (JSON-RPC 2.0 line-by-line).
 *
 * <p>This is the transport used by Claude Desktop and most MCP clients.
 * Register it in your {@code claude_desktop_config.json}:
 *
 * <pre>
 * {
 *   "mcpServers": {
 *     "kitchen-sink": {
 *       "command": "java",
 *       "args": ["-cp", "/path/to/uniapi-1.1.0-SNAPSHOT.jar",
 *                "com.calpano.uniapi.demo.McpStdioDemo"]
 *     }
 *   }
 * }
 * </pre>
 *
 * Or pipe JSON lines directly for testing:
 * <pre>
 *   echo '{"jsonrpc":"2.0","method":"tools/list","params":{},"id":1}' \
 *     | java -cp target/uniapi-1.1.0-SNAPSHOT.jar com.calpano.uniapi.demo.McpStdioDemo
 * </pre>
 */
public class McpStdioDemo {
    public static void main(String[] args) throws Exception {
        new McpStdioServer(new KitchenSinkExecutor()).serve(System.in, System.out);
    }
}
