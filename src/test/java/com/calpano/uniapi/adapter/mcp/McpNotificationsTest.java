package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.demo.KitchenSinkExecutor;
import org.junit.jupiter.api.Test;

import static com.google.common.truth.Truth.assertThat;

/** JSON-RPC answers requests, never notifications: a message without an id gets no reply at all. */
class McpNotificationsTest {

    final McpHandler handler = new McpHandler(new KitchenSinkExecutor());

    @Test
    void notificationsGetNoAnswer() {
        assertThat(handler.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")).isNull();
        assertThat(handler.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1}}")).isNull();
        assertThat(handler.handle("{\"jsonrpc\":\"2.0\",\"method\":\"something/unknown\"}")).isNull();
    }

    @Test
    void anUnknownRequestIsMethodNotFound() {
        assertThat(handler.handle("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"resources/list\"}"))
                .contains("\"code\":-32601");
    }

    @Test
    void pingIsAnsweredWithAnEmptyResult() {
        assertThat(handler.handle("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"ping\"}"))
                .isEqualTo("{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":4}");
    }
}
