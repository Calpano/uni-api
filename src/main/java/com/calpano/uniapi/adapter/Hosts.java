package com.calpano.uniapi.adapter;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

/**
 * Which interface uni-api's HTTP servers bind: {@code UniApiRestServer}, {@code McpStreamableServer} and
 * {@code McpSseServer}. {@code start(port)}, and {@code start(null, port)}, bind {@link #LOOPBACK}, so that only this
 * machine reaches the server; a server meant for the network says so with {@code start(Hosts.ALL_INTERFACES, port)}
 * (or a host of its own), and is told in the log, at {@code WARN}, that it is reachable from other machines.
 *
 * <p>Decided 2026-12-11 (round-7 feedback): until then {@code start(port)} bound every interface, and a tool that
 * started its MCP server with it (shannon's {@code send_message}) answered anyone on the network. See
 * {@code CHANGELOG.adoc}, 2.1.0.
 */
public final class Hosts {

    /** The loopback interface, IPv4: the default. */
    public static final String LOOPBACK = "127.0.0.1";
    /** Every interface: what {@code start(port)} bound before 2.1.0, for a server meant for the network. */
    public static final String ALL_INTERFACES = "0.0.0.0";

    private static final Set<String> WILDCARDS = Set.of("0.0.0.0", "::", "[::]", "0:0:0:0:0:0:0:0", "*");
    private static final Logger LOG = LoggerFactory.getLogger(Hosts.class);

    private Hosts() {}

    /** The host to bind: {@code host}, or {@link #LOOPBACK} for null or blank. */
    public static String orLoopback(@Nullable String host) {
        return host == null || host.isBlank() ? LOOPBACK : host.strip();
    }

    /** Whether {@code host} is every interface ({@code 0.0.0.0}, {@code ::}). */
    public static boolean isAllInterfaces(String host) {
        return WILDCARDS.contains(host.strip());
    }

    /**
     * The host to bind for {@code host} as {@code start(host, port)} got it ({@link #orLoopback}); for every
     * interface, a warning in the log that {@code server} is reachable from other machines.
     */
    public static String bind(@Nullable String host, String server, int port) {
        String bound = orLoopback(host);
        // a server the network reaches may be called by this machine's name: look it up now, not on the first request
        if (!CrossSiteGuard.isLoopbackName(bound) && !CrossSiteGuard.isLoopbackAddress(bound)) MachineNames.warmUp();
        if (isAllInterfaces(bound)) {
            String message = warning(server, bound, port);
            // once per host and port: a server started again (after a failed attempt, on a restart), or a host's own
            // call of bind for the address it then passes to start, is not told twice (round-8 feedback); port 0
            // picks a new port each time, so every such start is its own
            if (port == 0 || WARNED.add(bound + "|" + port)) {
                if (isQuiet()) LOG.info(message);
                else warn(message);
            }
        }
        return bound;
    }

    /**
     * Logs the all-interfaces line of {@link #bind} at {@code INFO}, not {@code WARN}, and not on standard error where
     * there is no logging provider: for a server in a container, which must bind every interface and whose port is
     * published on {@code 127.0.0.1}, so that the warning is wrong there on every start. Whoever runs it can say the
     * same without a code change: system property {@code uniapi.bindWarning=off}, or environment variable
     * {@code UNIAPI_BIND_WARNING=off} (as in a {@code Dockerfile}'s {@code ENV}). Decided 2026-12-11 (round-10
     * feedback); rejected: telling from inside the container whether the port is published on 127.0.0.1, which it
     * cannot see, and dropping the line, which hides it from whoever looks.
     */
    public static void quiet(boolean quiet) {
        Hosts.quiet = quiet;
    }

    /** Whether {@link #quiet(boolean)}, {@code -Duniapi.bindWarning=off} or {@code UNIAPI_BIND_WARNING=off} says so. */
    public static boolean isQuiet() {
        return quiet || isOff(System.getProperty("uniapi.bindWarning")) || isOff(System.getenv("UNIAPI_BIND_WARNING"));
    }

    private static boolean isOff(@Nullable String value) {
        if (value == null) return false;
        String v = value.strip().toLowerCase(java.util.Locale.ROOT);
        return v.equals("off") || v.equals("false") || v.equals("0") || v.equals("no") || v.equals("info");
    }

    private static volatile boolean quiet;

    /**
     * Logs at {@code WARN}; where the application has no SLF4J provider, which uni-api no longer brings (round-9
     * feedback), also on standard error, so that a server open to the network is never silent about it. Standard
     * error, not out: on an MCP stdio server standard output is the protocol's.
     */
    static void warn(String message) {
        LOG.warn(message);
        if (noLoggingProvider()) {
            System.err.println("WARN " + Hosts.class.getName() + " - " + message);
            System.err.flush();
        }
    }

    /** Whether SLF4J found no provider and drops every log line (its no-operation fallback). */
    static boolean noLoggingProvider() {
        return LoggerFactory.getILoggerFactory() instanceof org.slf4j.helpers.NOPLoggerFactory;
    }

    /**
     * What the log says of a server bound to every interface, in words for whoever runs it, not for its programmer:
     * {@code The REST server listens on all interfaces (0.0.0.0:8183): reachable from other machines; bind 127.0.0.1 to
     * keep it local, or in a container publish the port on 127.0.0.1 (-p 127.0.0.1:8183:8183)}. Decided 2026-12-11
     * (round-8 feedback); before, it named the Java method {@code start(port)}. The container advice decided
     * 2026-12-11 (round-9 feedback): a server in a container must bind every interface of the container to be
     * reached at all, and is kept to the host's loopback where the port is published.
     */
    public static String warning(String server, String host, int port) {
        return server + " listens on all interfaces (" + host + ":" + (port == 0 ? "<any>" : String.valueOf(port))
                + "): reachable from other machines; bind " + LOOPBACK + " to keep it local, or in a container publish "
                + "the port on " + LOOPBACK + (port == 0 ? "" : " (-p " + LOOPBACK + ":" + port + ":" + port + ")");
    }

    private static final Set<String> WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();
}
