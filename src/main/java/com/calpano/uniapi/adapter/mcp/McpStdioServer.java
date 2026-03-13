package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.executor.IExecutor;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

public class McpStdioServer {

    private final McpHandler handler;

    public McpStdioServer(IExecutor executor) {
        this.handler = new McpHandler(executor);
    }

    /**
     * Block and serve until the stream closes. Call on a background thread for testing.
     */
    public void serve(InputStream in, OutputStream out) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        PrintWriter writer = new PrintWriter(out, false);

        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank()) continue;
            String response = handler.handle(line);
            if (response != null) {
                writer.print(response + "\n");
                writer.flush();
            }
        }
    }
}
