package com.calpano.uniapi.demo;

import com.calpano.uniapi.adapter.rest.UniApiRestServer;

/**
 * Starts the kitchen-sink demo as a REST server on port 8080.
 *
 * <pre>
 *   java -cp target/uniapi-1.1.0-SNAPSHOT.jar com.calpano.uniapi.demo.RestDemo
 * </pre>
 *
 * Press Ctrl-C to stop.
 */
public class RestDemo {
    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        UniApiRestServer server = new UniApiRestServer(new KitchenSinkExecutor()).start(port);
        System.out.println("REST demo listening on http://localhost:" + server.port());
        System.out.println("  GET  http://localhost:" + server.port() + "/api/operations");
        System.out.println("  POST http://localhost:" + server.port() + "/api/operations/{name}");
        System.out.println("  GET  http://localhost:" + server.port() + "/openapi.json");
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
    }
}
