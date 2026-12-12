package com.calpano.uniapi.adapter;

import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.OperationError;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Keeps web pages in the user's browser from calling uni-api's HTTP servers, {@code UniApiRestServer} (with MCP
 * mounted at {@code mcp(path)}), {@code McpStreamableServer} and {@code McpSseServer}. Binding the loopback keeps other
 * machines out, not a page: a cross-site {@code POST} with {@code Content-Type: text/plain} is a CORS "simple request"
 * that the browser sends without asking, and a page whose DNS name is rebound to 127.0.0.1 is even same-origin. Either
 * could run an operation, or an MCP tool, on a server on the user's machine. The MCP specification (2025-03-26,
 * 2025-06-18) says servers must validate {@code Origin} for this reason.
 *
 * <p>Each server checks every request, before any route runs:
 * <ol>
 *   <li>{@code Origin}: absent (no browser: {@code curl}, an MCP client, Java's {@code HttpClient}) passes; so does a
 *       page on a loopback origin ({@code http://localhost:5173}, {@code http://127.0.0.1:*}, {@code http://[::1]:*},
 *       any port, so a Vite dev server or its proxy works, and the names of the next point that are this machine), a
 *       page of the server's own origin (same {@code Host}) where that name is one the server trusts, and one of
 *       {@link #allowedOrigins(String...)}. Any other is {@code 403 FORBIDDEN_ORIGIN}, also {@code null}.</li>
 *   <li>{@code Host}, against DNS rebinding. Always answered: the loopback names, {@code localhost},
 *       {@code *.localhost}, {@code 127.x.x.x}, {@code [::1]}; the names container runtimes give the host machine
 *       ({@link #HOST_MACHINE_NAMES}, {@code host.docker.internal}); this machine's own names ({@link MachineNames},
 *       {@code MaxxBook.local}; round 11); those of {@link #allowedLoopbackHosts(String...)}, of
 *       {@link #alsoAllowedHosts(String...)} and of {@link #allowedHosts(String...)}. Where {@code allowedHosts} names
 *       none, also an IP address, and, for a request that did not come in over the loopback interface, a name without
 *       a dot (a container's service name). A DNS name with a dot that is none of these is {@code 403 FORBIDDEN_HOST}:
 *       it is what a page whose name was rebound to this server sends, over the loopback or through a port a container
 *       publishes on 127.0.0.1 alike. {@code alsoAllowedHosts} adds names; {@code allowedHosts} restricts: where it
 *       names any host, every request is held to them and the always-answered names.</li>
 *   <li>{@code Content-Type} of a {@code POST} to {@code /api/operations/{name}} and to MCP: {@code application/json}
 *       (or {@code application/*+json}), so that a browser must ask (preflight) before it sends one cross-site;
 *       else {@code 415 UNSUPPORTED_MEDIA_TYPE}. A {@code POST} without a body and without a type passes.
 *       ({@link #jsonBody})</li>
 * </ol>
 * {@code "*"} in either list turns that check off; {@code allowedHosts("*")} answers any {@code Host}, but a page of
 * a DNS name it does not trust is still not the server's own origin. Decided 2026-12-11 (round-9 feedback): before,
 * none of this was checked, and {@code curl -H 'Content-Type: text/plain' -H 'Origin: http://evil.example'
 * …/api/operations/set -d '{…}'} ran the operation. It does what cardui's {@code CardServer.loopbackOnly} and shannon's
 * {@code LoopbackOnly} do, so that they can drop their own guards ({@code allowedHosts("localhost")} holds a server on
 * {@code 0.0.0.0} to loopback names, as cardui's guard does).
 *
 * <p>Decided 2026-12-11 (round-10 feedback): the {@code Host} check of round 9 ran only for requests that came in over
 * the loopback, so that a server in a container, whose port is published on the host's 127.0.0.1 and whose requests
 * arrive on the container's {@code eth0}, answered {@code Host: evil.example} with {@code Origin: http://evil.example}
 * as its own page; now a dotted DNS name is refused whichever interface a request came in on, and an origin equal to
 * the {@code Host} is the server's own only where the {@code Host} is trusted. And Docker Desktop delivers a
 * container's connection to {@code host.docker.internal} over the host's loopback, where round 9 refused that name;
 * now it and the other {@link #HOST_MACHINE_NAMES} are loopback names. See {@code doc/features/api-wide-errors.adoc}.
 *
 * <p>Decided 2026-12-11 (round-11 feedback): this machine's own names ({@link MachineNames}) are answered as
 * {@code host.docker.internal} is, so that a phone that opens {@code http://MaxxBook.local:8080} is no longer
 * {@code 403 FORBIDDEN_HOST}; a rebinding attacker controls the DNS of the attacker's name, not of this machine's.
 * {@link #alsoAllowedHosts(String...)} adds a name without refusing anything else, and every message advises it
 * (the round-10 messages advised {@code allowedHosts(..)}, which refused IP addresses once followed). The messages
 * quote the host without its port, and {@link #hostHint(String)} and {@link #originHint(String)} replace their
 * advice for an application whose users cannot call Java methods.
 *
 * <p>Decided 2026-12-11 (round-12 feedback): a page of one of this machine's own IP addresses, any port, is a local
 * origin, as one of {@code 127.0.0.1} is ({@link #machineAddresses}); the refusals no longer claim this machine's own
 * names where the guard has none ({@code machineNames(List::of)}); and the hints take the placeholders {@code {host}},
 * {@code {port}} and {@code {origin}}.
 */
public final class CrossSiteGuard {

    /**
     * Names that container runtimes give the host machine, which no web page can rebind to a server: Docker's
     * {@code host.docker.internal} and {@code gateway.docker.internal}, Podman's {@code host.containers.internal},
     * Lima's (and Colima's) {@code host.lima.internal}. They are under {@code .internal}, a top-level domain reserved
     * for private use that public DNS never answers, and the runtime itself resolves them. Taken as loopback names:
     * Docker Desktop delivers a container's connection to {@code host.docker.internal} over the host's loopback, where
     * any other name is refused. Decided 2026-12-11 (round-10 feedback).
     */
    public static final List<String> HOST_MACHINE_NAMES = List.of("host.docker.internal", "gateway.docker.internal",
            "host.containers.internal", "host.lima.internal");

    private final Set<String> origins = new LinkedHashSet<>();
    private final Set<String> hosts = new LinkedHashSet<>();
    private final Set<String> loopbackHosts = new LinkedHashSet<>();
    private final Set<String> alsoHosts = new LinkedHashSet<>();
    private Supplier<? extends Collection<String>> machineNames = MachineNames.system();
    private Supplier<? extends Collection<String>> machineAddresses = MachineNames.addresses();
    private @Nullable String hostHint;
    private @Nullable String originHint;

    /**
     * Origins of pages that may call the server besides the loopback ones and its own:
     * {@code "https://app.example.com"}, {@code "http://intranet:8080"}; {@code "*"} for any (the check off).
     * Scheme, host and port as the browser sends them; a default port may be left out.
     */
    public CrossSiteGuard allowedOrigins(String... origins) {
        for (String o : origins) {
            if (o == null || o.isBlank()) continue;
            this.origins.add(o.strip().equals("*") ? "*" : normalizeOrigin(o.strip()));
        }
        return this;
    }

    /**
     * <b>Only</b> these host names, besides this machine's: {@code "api.example.com"}, {@code "my-service"}, or with a
     * port, {@code "my-service:8080"}; {@code "*"} for any (the check off). Restrictive: once one is named, every
     * request is held to them, the loopback names, this machine's own names ({@link #HOST_MACHINE_NAMES}, its host
     * name, {@link #allowedLoopbackHosts(String...)}) and {@link #alsoAllowedHosts(String...)}, whichever interface it
     * came in on: IP addresses ({@code http://192.168.1.20:8080} from a phone) and names without a dot (a container's
     * service name) are refused then too. {@code allowedHosts("localhost")} keeps a server on {@code 0.0.0.0} to
     * loopback names. To add a name and refuse nothing else, use {@link #alsoAllowedHosts(String...)}, which is what
     * every {@code FORBIDDEN_HOST} message advises. Round 11: this machine's own names are among those always answered.
     */
    public CrossSiteGuard allowedHosts(String... hosts) {
        for (String h : hosts) {
            if (h == null || h.isBlank()) continue;
            this.hosts.add(h.strip().toLowerCase(Locale.ROOT));
        }
        return this;
    }

    /**
     * Names that are this machine as much as {@code localhost} is: accepted as {@code Host} on every request, and as
     * the name of a page's {@code Origin} on any port, as the loopback names are, without holding any other request to
     * a list (which {@link #allowedHosts(String...)} does). For names of the host machine that
     * {@link #HOST_MACHINE_NAMES} and {@link MachineNames} do not know ({@code "host.orb.internal"}, a name in
     * {@code /etc/hosts}); a name that public DNS can point elsewhere is no such name. A name the server is reached
     * by, whose pages on other ports are no business of this machine, is {@link #alsoAllowedHosts(String...)}'s.
     * Decided 2026-12-11 (round-10 feedback).
     */
    public CrossSiteGuard allowedLoopbackHosts(String... names) {
        for (String h : names) {
            if (h == null || h.isBlank()) continue;
            this.loopbackHosts.add(withoutTrailingDot(h.strip().toLowerCase(Locale.ROOT)));
        }
        return this;
    }

    /**
     * Host names the server is answered by <b>as well</b>: {@code "mybox.fritz.box"}, {@code "api.example.com"} (a
     * reverse proxy's domain), {@code "svc.ns"}, or with a port, {@code "api.example.com:8443"}; {@code "*"} for any
     * (the check off, as {@code allowedHosts("*")}). Additive: everything answered without it, IP addresses and, from
     * the network, names without a dot, is still answered. A page of such a name is the server's own origin when it
     * is served by this server (same {@code Host}); a page of that name on another port needs
     * {@link #allowedOrigins(String...)}. Every {@code FORBIDDEN_HOST} message points here. Decided 2026-12-11
     * (round-11 feedback): the messages advised {@link #allowedHosts(String...)}, which holds every request to the
     * names it is given, so that following the advice for {@code mybox.local} refused the phone that used the address.
     */
    public CrossSiteGuard alsoAllowedHosts(String... hosts) {
        for (String h : hosts) {
            if (h == null || h.isBlank()) continue;
            String host = h.strip().toLowerCase(Locale.ROOT);
            if (host.equals("*")) this.hosts.add("*");
            else this.alsoHosts.add(withoutTrailingDot(host));
        }
        return this;
    }

    /** The host names {@link #alsoAllowedHosts(String...)} added. */
    public List<String> alsoAllowedHosts() {
        return List.copyOf(alsoHosts);
    }

    /**
     * Where this machine's own names come from ({@link MachineNames#system()} by default); {@code List::of} answers
     * none. For tests, and for an application that knows them better. Names are compared in lower case and without a
     * trailing dot; give them as {@link MachineNames#variants} makes them (with and without {@code .local}).
     * Decided 2026-12-11 (round-11 feedback).
     */
    public CrossSiteGuard machineNames(Supplier<? extends Collection<String>> names) {
        this.machineNames = names;
        return this;
    }

    /**
     * Where this machine's own IP addresses come from ({@link MachineNames#addresses()} by default, its network
     * interfaces); {@code List::of} answers none. A page of one of them, on any port, is a local origin, as a page of
     * {@code localhost} is: {@code http://192.168.1.20:5173}, the Vite dev server on this machine opened by its LAN
     * address. Only the {@code Origin} is compared with them; an address as {@code Host} passes anyway (unless
     * {@link #allowedHosts(String...)} names hosts). Decided 2026-12-11 (round-12 feedback).
     */
    public CrossSiteGuard machineAddresses(Supplier<? extends Collection<String>> addresses) {
        this.machineAddresses = addresses;
        return this;
    }

    /**
     * The advice at the end of a {@code FORBIDDEN_HOST} message, in place of uni-api's, which says only {@code the
     * application can allow it} (since round 16; the builder method goes to the log): for an application that has a
     * way, say {@code "start it with --allow-host {host}"}. Null for uni-api's. Decided 2026-12-11 (round-11
     * feedback).
     *
     * <p>Placeholders, filled from the request (round 12): {@code {host}}, the {@code Host} header's name without its
     * port; {@code {port}}, its port, or where it has none the port the request came in on (where the server tells
     * it), else empty; {@code {origin}}, the {@code Origin} header, else empty. Characters that are no part of a host
     * name or origin ({@code "}, {@code \}, control characters) are shown as {@code ?}.
     */
    public CrossSiteGuard hostHint(@Nullable String hint) {
        this.hostHint = hint == null || hint.isBlank() ? null : hint.strip();
        return this;
    }

    /**
     * The advice at the end of a {@code FORBIDDEN_ORIGIN} message, in place of uni-api's ({@code the server's
     * allowedOrigins(..) can name others}); null for uni-api's. Decided 2026-12-11 (round-11 feedback). The
     * placeholders of {@link #hostHint(String)}: {@code "start it with --allow-origin {origin}"} (round 12).
     */
    public CrossSiteGuard originHint(@Nullable String hint) {
        this.originHint = hint == null || hint.isBlank() ? null : hint.strip();
        return this;
    }

    /** The names {@link #allowedLoopbackHosts(String...)} added. */
    public List<String> allowedLoopbackHosts() {
        return List.copyOf(loopbackHosts);
    }

    /** The origins {@link #allowedOrigins(String...)} added, normalized. */
    public List<String> allowedOrigins() {
        return List.copyOf(origins);
    }

    /** The host names {@link #allowedHosts(String...)} added. */
    public List<String> allowedHosts() {
        return List.copyOf(hosts);
    }

    /**
     * Why a request with these headers is refused, as the error to answer with ({@code FORBIDDEN_HOST} or
     * {@code FORBIDDEN_ORIGIN}, 403); null where it is not.
     *
     * @param host         the {@code Host} header, {@code name[:port]}
     * @param origin       the {@code Origin} header
     * @param overLoopback whether the request reached the server over the loopback interface (its local address is a
     *                     loopback address)
     */
    public @Nullable OperationError check(@Nullable String host, @Nullable String origin, boolean overLoopback) {
        return check(host, origin, overLoopback, -1);
    }

    /**
     * {@link #check(String, String, boolean)}, with the port the request came in on ({@code -1} for unknown), which
     * fills {@code {port}} in {@link #hostHint(String)} and {@link #originHint(String)} where the {@code Host} header
     * has none.
     */
    public @Nullable OperationError check(@Nullable String host, @Nullable String origin, boolean overLoopback,
                                          int localPort) {
        Request request = new Request(host, origin, localPort);
        String hostPort = host == null ? null : host.strip().toLowerCase(Locale.ROOT);
        boolean hostTrusted = false;
        if (hostPort != null) {
            String name = withoutTrailingDot(hostName(hostPort));
            hostTrusted = trusted(name, hostPort, overLoopback);
            if (!hostTrusted && !hosts.contains("*"))
                return refusal(StandardErrors.FORBIDDEN_HOST, hostMessage(name, quote(hostName(host.strip())), overLoopback, request));
        }
        if (origin == null || origins.contains("*")) return null;
        String o = origin.strip();
        boolean ownName = false;
        if (!o.equalsIgnoreCase("null")) {
            String normalized = normalizeOrigin(o);
            int scheme = normalized.indexOf("://");
            String s = scheme < 0 ? "" : normalized.substring(0, scheme);
            String authority = scheme < 0 ? "" : normalized.substring(scheme + 3);
            boolean web = s.equals("http") || s.equals("https");
            String originName = withoutTrailingDot(hostName(authority));
            if (web && (isLoopbackName(originName) || HOST_MACHINE_NAMES.contains(originName)
                    || loopbackHosts.contains(originName))) return null;
            // the server's own page: only by a name it trusts; a rebound name is the server's "own" too (round 10)
            ownName = web && hostPort != null && authority.equals(withoutDefaultPort(s, hostPort));
            if (ownName && hostTrusted) return null;
            if (origins.contains(normalized)) return null;
            // a page of this machine's own name, any port, as of localhost; asked last: only a refusal waits for it
            if (web && isMachineName(originName)) return null;
            // a page of one of this machine's own addresses, any port, as of 127.0.0.1 (round 12)
            if (web && isMachineAddress(originName)) return null;
        }
        if (ownName)
            return refusal(StandardErrors.FORBIDDEN_ORIGIN, "Requests from a page of " + quote(o) + " are not allowed: "
                    + "this server answers pages of its own origin only by a name it trusts, and a page whose DNS name "
                    + "points to this server is refused (DNS rebinding); " + (originHint != null
                    ? request.fill(originHint) : forDevelopers("the application can allow that name, or the page",
                    "alsoAllowedHosts(..) allows the name, allowedOrigins(..) the page")));
        return refusal(StandardErrors.FORBIDDEN_ORIGIN, "Requests from a page of " + quote(o) + " are not allowed: "
                + "this server answers pages of its own origin, " + localOrigins() + "; "
                + (originHint != null ? request.fill(originHint) : forDevelopers("the application can allow others",
                "allowedOrigins(..) names them")));
    }

    /**
     * The pages answered besides the server's own, as a refusal says them: {@code of localhost and of this machine's
     * own names and addresses}; without the names or addresses the guard has none of (round 12: the phrase stayed when
     * {@code machineNames(List::of)} had turned the names off).
     */
    private String localOrigins() {
        boolean names = hasMachineNames(), addresses = hasMachineAddresses();
        if (!names && !addresses) return "of localhost and of the names container runtimes give this machine "
                + "(host.docker.internal and similar)";
        return "of localhost and of this machine's own " + (names && addresses ? "names and addresses"
                : names ? "names" : "addresses");
    }

    private boolean hasMachineNames() {
        Collection<String> names = machineNames.get();
        return names != null && !names.isEmpty();
    }

    private boolean hasMachineAddresses() {
        Collection<String> addresses = machineAddresses.get();
        return addresses != null && !addresses.isEmpty();
    }

    /** Whether an IP address literal is one of this machine's own ({@link #machineAddresses}); asks only for one. */
    private boolean isMachineAddress(String name) {
        if (!isIpLiteral(name)) return false;
        String address = MachineNames.address(name);
        if (address == null) return false;
        Collection<String> addresses = machineAddresses.get();
        if (addresses == null) return false;
        for (String a : addresses) if (address.equals(MachineNames.address(a))) return true;
        return false;
    }

    /** What a hint's placeholders are filled from: the request's {@code Host}, {@code Origin} and local port. */
    private record Request(@Nullable String host, @Nullable String origin, int localPort) {
        String fill(String hint) {
            if (hint.indexOf('{') < 0) return hint;
            String h = host == null ? "" : host.strip();
            String name = hostName(h);
            String port = h.length() > name.length() && h.charAt(name.length()) == ':' ? h.substring(name.length() + 1)
                    : localPort > 0 ? String.valueOf(localPort) : "";
            return hint.replace("{host}", plain(name)).replace("{port}", plain(port))
                    .replace("{origin}", plain(origin == null ? "" : origin.strip()));
        }
    }

    /**
     * Whether a request by the host name {@code name} ({@code hostPort} with its port) is answered: a loopback name,
     * a reserved name of the host machine ({@link #HOST_MACHINE_NAMES}), this machine's own names
     * ({@link #machineNames}) or one of {@link #allowedLoopbackHosts(String...)} always; one of
     * {@link #allowedHosts(String...)} or {@link #alsoAllowedHosts(String...)}; and where {@code allowedHosts} names
     * none, an IP address literal, and, for a request that did not come in over the loopback, a name without a dot (a
     * container's service name). A DNS name with a dot is what a rebinding page sends. This machine's names are
     * asked last, so that only a request refused otherwise waits for their lookup.
     */
    private boolean trusted(String name, String hostPort, boolean overLoopback) {
        if (isLoopbackName(name) || HOST_MACHINE_NAMES.contains(name) || loopbackHosts.contains(name)) return true;
        if (hosts.contains(name) || hosts.contains(hostPort)) return true;
        if (alsoHosts.contains(name) || alsoHosts.contains(hostPort)) return true;
        if (!namesHosts()) {
            if (isIpLiteral(name)) return true;
            if (!overLoopback && !name.isEmpty() && name.indexOf('.') < 0) return true;
        }
        return isMachineName(name);
    }

    /** Whether a name is one of this machine's own ({@link #machineNames}); asks for them only for a plain name. */
    private boolean isMachineName(String name) {
        if (name.isEmpty() || name.startsWith("[") || isIpLiteral(name)) return false;
        Collection<String> names = machineNames.get();
        return names != null && names.contains(name);
    }

    /** Whether {@link #allowedHosts(String...)} holds requests to the names it gives (some, and not {@code "*"}). */
    private boolean namesHosts() {
        return !hosts.isEmpty() && !hosts.contains("*");
    }

    /**
     * The message of a refused {@code Host}: in words of what was refused and why, and what to do, which
     * {@link #hostHint(String)} replaces. The host is quoted without its port.
     */
    private String hostMessage(String name, String shown, boolean overLoopback, Request request) {
        if (isIpLiteral(name))
            return "This server answers requests to " + describeHosts() + ", not to " + shown + ", an address rather "
                    + "than a name: a reverse proxy, or a client that reached this server by another address, sent it "
                    + "(not DNS rebinding, which needs a name); " + hint("the application can allow it", request);
        if (namesHosts())
            return "This server answers requests to " + describeHosts() + ", not to " + shown + (overLoopback
                    ? "; a page whose name points to this machine is refused (DNS rebinding)" : "")
                    + "; " + hint("the application can allow it", request);
        if (overLoopback)
            return "This server answers requests over the loopback to IP addresses, " + describeHosts() + ", not to "
                    + shown + ": a page whose DNS name points to this machine is refused (DNS rebinding); "
                    + hint("the application can allow it", request);
        return "This server answers requests to IP addresses, names without a dot (a container's service name), "
                + describeHosts() + ", not to " + shown + ": a page whose DNS name points to this server is refused "
                + "(DNS rebinding); " + hint("the application can allow it where it is reached by a DNS name, behind a reverse "
                + "proxy or by its domain", request);
    }

    private String hint(String standard, Request request) {
        return hostHint != null ? request.fill(hostHint) : forDevelopers(standard, "alsoAllowedHosts(..) adds the name");
    }

    /**
     * The advice of a refusal as the person who reads it is told it ({@code the application can allow it}), and the
     * builder method that does it for the log, where the application's developer reads it. Decided 2026-12-12
     * (round-16 feedback): the messages named {@code alsoAllowedHosts(..)} and {@code allowedOrigins(..)}, Java the
     * user of a CLI or a web page cannot call.
     */
    private static String forDevelopers(String advice, String how) {
        LOG.info("Cross-site guard refused a request; {} (CrossSiteGuard, UniApiRestServer, McpStreamableServer, "
                + "McpSseServer)", how);
        return advice;
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CrossSiteGuard.class);

    /**
     * Why the body of a {@code POST} to {@code /api/operations/{name}} or to MCP is refused: a {@code Content-Type}
     * that is not JSON, or none with a body ({@code 415 UNSUPPORTED_MEDIA_TYPE}); null where it is JSON, or where there
     * is neither a body nor a type.
     */
    public static @Nullable OperationError jsonBody(@Nullable String contentType, boolean hasBody) {
        if (contentType == null || contentType.isBlank()) {
            if (!hasBody) return null;
            return refusal(StandardErrors.UNSUPPORTED_MEDIA_TYPE, "The body must be sent with Content-Type: "
                    + "application/json, and was sent without a Content-Type (curl: --json, or -H 'Content-Type: "
                    + "application/json')");
        }
        String type = contentType.strip().toLowerCase(Locale.ROOT);
        int semi = type.indexOf(';');
        if (semi >= 0) type = type.substring(0, semi).strip();
        if (type.equals("application/json") || type.startsWith("application/") && type.endsWith("+json")) return null;
        return refusal(StandardErrors.UNSUPPORTED_MEDIA_TYPE, "The body must be sent with Content-Type: "
                + "application/json, not " + type + (type.equals("application/x-www-form-urlencoded")
                ? " (curl -d sends that; use --json, or -H 'Content-Type: application/json')" : ""));
    }

    /** Whether a host name (without port) is a loopback name: {@code localhost}, {@code *.localhost}, 127.x.x.x, [::1]. */
    public static boolean isLoopbackName(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".")) n = n.substring(0, n.length() - 1);
        return n.equals("localhost") || n.endsWith(".localhost") || n.equals("[::1]") || n.equals("::1")
                || n.matches("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    }


    /** Whether a host name (without port) is an IP address literal: {@code 192.168.1.20}, {@code [fe80::1]}. */
    public static boolean isIpLiteral(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.startsWith("[")) return n.matches("\\[[0-9a-f:.]*:[0-9a-f:.]*(%[0-9a-z._%-]+)?]");
        return n.matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    }

    private static String withoutTrailingDot(String name) {
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }

    /** Whether an IP address literal, as a servlet's {@code getLocalAddr()} gives it, is a loopback address. */
    public static boolean isLoopbackAddress(@Nullable String address) {
        if (address == null) return false;
        String a = address.strip().toLowerCase(Locale.ROOT);
        if (a.startsWith("[") && a.endsWith("]")) a = a.substring(1, a.length() - 1);
        int zone = a.indexOf('%');
        if (zone >= 0) a = a.substring(0, zone);
        return a.startsWith("127.") || a.equals("::1") || a.equals("0:0:0:0:0:0:0:1") || a.startsWith("::ffff:127.");
    }

    /** The name in {@code host[:port]}: {@code localhost:8724} → {@code localhost}, {@code [::1]:8724} → {@code [::1]}. */
    static String hostName(String hostPort) {
        if (hostPort.startsWith("[")) {
            int end = hostPort.indexOf(']');
            return end < 0 ? hostPort : hostPort.substring(0, end + 1);
        }
        int colon = hostPort.lastIndexOf(':');
        return colon < 0 || hostPort.indexOf(':') != colon ? hostPort : hostPort.substring(0, colon);
    }

    /** {@code HTTP://Example.com:80/} → {@code http://example.com}: lower case, no default port, no path. */
    static String normalizeOrigin(String origin) {
        String o = origin.toLowerCase(Locale.ROOT);
        while (o.endsWith("/")) o = o.substring(0, o.length() - 1);
        int scheme = o.indexOf("://");
        if (scheme < 0) return o;
        String s = o.substring(0, scheme);
        String authority = o.substring(scheme + 3);
        int slash = authority.indexOf('/');
        if (slash >= 0) authority = authority.substring(0, slash);
        return s + "://" + withoutDefaultPort(s, authority);
    }

    private static String withoutDefaultPort(String scheme, String authority) {
        if (scheme.equals("http") && authority.endsWith(":80")) return authority.substring(0, authority.length() - 3);
        if (scheme.equals("https") && authority.endsWith(":443")) return authority.substring(0, authority.length() - 4);
        return authority;
    }

    /**
     * The names this server answers by, each once: {@code localhost, 127.0.0.1, [::1]}, those it was given, and
     * {@code this machine's own names (its host name, host.docker.internal and similar)}, or where the guard has none
     * of this machine's names ({@code machineNames(List::of)}), {@code the names container runtimes give this machine
     * (host.docker.internal and similar)} (round 12). The host name itself is not told: a page whose name was rebound
     * to this server reads the answer.
     */
    private String describeHosts() {
        Set<String> names = new LinkedHashSet<>(List.of("localhost", "127.0.0.1", "[::1]"));
        names.addAll(loopbackHosts);
        for (String h : hosts) if (!h.equals("*")) names.add(h);
        names.addAll(alsoHosts);
        return String.join(", ", names) + (hasMachineNames()
                ? " and this machine's own names (its host name, host.docker.internal and similar)"
                : " and the names container runtimes give this machine (host.docker.internal and similar)");
    }

    private static String quote(String s) {
        return "\"" + plain(s) + "\"";
    }

    /** A header's value as a message shows it: at most 80 characters, quotes, backslashes and controls as {@code ?}. */
    private static String plain(String s) {
        String shown = s.length() > 80 ? s.substring(0, 80) + "…" : s;
        return shown.replaceAll("[\\p{Cntrl}\"\\\\]", "?");
    }

    private static OperationError refusal(OperationError standard, String message) {
        return com.calpano.uniapi.model.ModelBuilder.error(standard.code(), message)
                .httpStatus(standard.resolvedHttpStatus()).build();
    }
}
