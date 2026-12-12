package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.adapter.StdStreams;
import com.calpano.uniapi.executor.IExecutor;

import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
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
    /**
     * Serves on standard input and output, the stream {@link StdStreams#protect()} kept, so that
     * nothing else can write to the MCP channel. Call {@code StdStreams.protect()} first in
     * {@code main}, before anything can print.
     */
    public void serve(StdStreams std) throws IOException {
        serve(std.in(), std.out());
    }

    /**
     * Serves the messages of {@code in}, one per line, until it ends. Each line is read as bytes and decoded strictly:
     * a line that is not valid UTF-8 is {@code -32700 Parse error: the request is not valid UTF-8 (byte 10)}, where a
     * reader that replaced the bytes with U+FFFD ran the call with what was not sent (round-29 feedback). A line ends
     * at {@code \n}, {@code \r\n} or {@code \r}, as {@code BufferedReader.readLine} ends it; neither byte occurs
     * inside a character of UTF-8.
     */
    public void serve(InputStream in, OutputStream out) throws IOException {
        InputStream input = in instanceof BufferedInputStream ? in : new BufferedInputStream(in);
        PrintWriter writer = new PrintWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), false);

        byte[] line;
        while ((line = readLine(input)) != null) {
            if (isBlank(line)) continue;
            String response = handler.handle(line);
            if (response != null) {
                writer.print(response + "\n");
                writer.flush();
            }
        }
    }

    /** The bytes of the next line, without its end; null at the end of the stream. */
    private static byte @Nullable [] readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        boolean any = false;
        while ((b = in.read()) != -1) {
            any = true;
            if (b == '\n') return line.toByteArray();
            if (b == '\r') {
                in.mark(1);
                if (in.read() != '\n') in.reset();
                return line.toByteArray();
            }
            line.write(b);
        }
        return any ? line.toByteArray() : null;
    }

    private static boolean isBlank(byte[] line) {
        for (byte b : line) if (b != ' ' && b != '\t' && b != '\f' && b != 0x0B) return false;
        return true;
    }
}
