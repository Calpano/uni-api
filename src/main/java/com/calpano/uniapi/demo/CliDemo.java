package com.calpano.uniapi.demo;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;

import java.io.PrintWriter;

/**
 * Exposes the kitchen-sink demo as a CLI tool (picocli).
 *
 * <pre>
 *   java -cp target/uniapi-1.1.0-SNAPSHOT.jar com.calpano.uniapi.demo.CliDemo --help
 *   java -cp target/uniapi-1.1.0-SNAPSHOT.jar com.calpano.uniapi.demo.CliDemo ping
 *   java -cp target/uniapi-1.1.0-SNAPSHOT.jar com.calpano.uniapi.demo.CliDemo text format -m hello -u
 *   java -cp target/uniapi-1.1.0-SNAPSHOT.jar com.calpano.uniapi.demo.CliDemo math add 3.5 1.5
 * </pre>
 */
public class CliDemo {
    public static void main(String[] args) {
        UniApiCliRunner cli = new UniApiCliRunner(
                new KitchenSinkExecutor(),
                new PrintWriter(System.out, true),
                new PrintWriter(System.err, true));
        int exit = cli.run(args);
        System.exit(exit);
    }
}
