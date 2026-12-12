package com.calpano.uniapi.adapter;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The names of this machine, which {@link CrossSiteGuard} answers as it answers {@code localhost}: a phone or laptop on
 * the LAN that opens {@code http://MaxxBook.local:8080} sends {@code Host: MaxxBook.local:8080}, which round 10
 * refused as a DNS name with a dot. A rebinding page cannot send it: its attacker controls the DNS of the attacker's
 * own name, not of this machine's, so a browser sends this machine's name only to a server it reached by that name.
 *
 * <p>The names ({@link #variants}): the host name ({@code InetAddress.getLocalHost().getHostName()}), the canonical
 * name, environment variables {@code HOSTNAME} and {@code COMPUTERNAME}, {@code /etc/hostname}, and on macOS the
 * Bonjour name ({@code scutil --get LocalHostName}); each also with {@code .local} added or removed; lower case, without
 * a trailing dot; IP addresses and {@code localhost} left out. They are looked up once per JVM, on a daemon thread, the
 * first time a server binds an address other than the loopback ({@link #warmUp()}) or a request needs them: a host
 * name lookup can take seconds on a machine whose name DNS does not know, and must not hold up a start. A request
 * that would otherwise be refused waits for the lookup at most {@link #WAIT_MILLIS}; one that passes anyway never
 * waits. Decided 2026-12-11 (round-11 feedback).
 */
public final class MachineNames {

    /** How long a request that only this machine's names can let through waits for their lookup. */
    public static final long WAIT_MILLIS = 1500;
    /** How long {@code scutil --get LocalHostName} may take on macOS. */
    private static final long SCUTIL_MILLIS = 1000;

    private static volatile @Nullable CompletableFuture<Set<String>> lookup;

    private MachineNames() {}

    /**
     * This machine's names as {@link CrossSiteGuard} uses them by default: looked up once ({@link #warmUp()}), waited
     * for at most {@link #WAIT_MILLIS}, the empty set while the lookup is still running then (the next request asks
     * again) or where it failed.
     */
    public static Supplier<Set<String>> system() {
        return MachineNames::systemNames;
    }

    private static Set<String> systemNames() {
        try {
            return start().get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Set.of();
        } catch (Exception e) {
            return Set.of();
        }
    }

    /** Starts the lookup of this machine's names on a daemon thread, once per JVM; returns at once. */
    public static void warmUp() {
        start();
    }

    private static CompletableFuture<Set<String>> start() {
        CompletableFuture<Set<String>> f = lookup;
        if (f != null) return f;
        synchronized (MachineNames.class) {
            if (lookup != null) return lookup;
            CompletableFuture<Set<String>> created = new CompletableFuture<>();
            Thread t = new Thread(() -> {
                try {
                    created.complete(variants(lookUp()));
                } catch (Throwable e) {
                    created.complete(Set.of());
                }
            }, "uniapi-machine-names");
            t.setDaemon(true);
            lookup = created;
            t.start();
            return created;
        }
    }

    /**
     * The names as they are found, before {@link #variants}: host name, canonical name, {@code HOSTNAME},
     * {@code COMPUTERNAME}, {@code /etc/hostname}, macOS's {@code LocalHostName} with {@code .local}. Blocks for as
     * long as the system's name lookup takes.
     */
    static List<String> lookUp() {
        List<String> found = new ArrayList<>();
        try {
            InetAddress local = InetAddress.getLocalHost();
            found.add(local.getHostName());
            found.add(local.getCanonicalHostName());
        } catch (IOException | RuntimeException e) {
            // a host name DNS does not know: the other sources may still name it
        }
        addIfPresent(found, System.getenv("HOSTNAME"));
        addIfPresent(found, System.getenv("COMPUTERNAME"));
        try {
            Path etc = Path.of("/etc/hostname");
            if (Files.isRegularFile(etc) && Files.size(etc) < 1024)
                addIfPresent(found, Files.readString(etc, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            // unreadable: not this source
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            String bonjour = scutilLocalHostName();
            if (bonjour != null) found.add(bonjour + ".local");
        }
        return found;
    }

    /** macOS's Bonjour name ({@code MaxxBook} of {@code MaxxBook.local}), or null; never longer than a second. */
    private static @Nullable String scutilLocalHostName() {
        Path scutil = Path.of("/usr/sbin/scutil");
        if (!Files.isExecutable(scutil)) return null;
        Process p = null;
        try {
            p = new ProcessBuilder(scutil.toString(), "--get", "LocalHostName")
                    .redirectErrorStream(true).redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
                    .start();
            if (!p.waitFor(SCUTIL_MILLIS, TimeUnit.MILLISECONDS)) return null;
            if (p.exitValue() != 0) return null;
            String name = new String(p.getInputStream().readNBytes(256), StandardCharsets.UTF_8).strip();
            return name.matches("[A-Za-z0-9-]{1,63}") ? name : null;
        } catch (IOException | RuntimeException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (p != null && p.isAlive()) p.destroyForcibly();
        }
    }

    private static void addIfPresent(List<String> names, @Nullable String name) {
        if (name != null && !name.isBlank()) names.add(name.strip());
    }

    /**
     * This machine's own IP addresses, as {@link CrossSiteGuard} compares a page's {@code Origin} with them: those of
     * its network interfaces that are up, loopback ones left out, IPv6 without its zone. Enumerated on each call,
     * which the guard makes only for a page of an IP address that would be refused otherwise, so that an address
     * the machine got since (a new Wi-Fi) counts and one it gave up does not. Decided 2026-12-11 (round-12 feedback).
     */
    public static Supplier<Set<String>> addresses() {
        return MachineNames::interfaceAddresses;
    }

    private static Set<String> interfaceAddresses() {
        Set<String> out = new LinkedHashSet<>();
        try {
            var interfaces = java.net.NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) return Set.of();
            for (var ni : java.util.Collections.list(interfaces)) {
                try {
                    if (!ni.isUp() || ni.isLoopback()) continue;
                } catch (java.net.SocketException e) {
                    continue;
                }
                for (var a : java.util.Collections.list(ni.getInetAddresses())) {
                    if (a.isLoopbackAddress() || a.isAnyLocalAddress()) continue;
                    String literal = address(a.getHostAddress());
                    if (literal != null) out.add(literal);
                }
            }
        } catch (java.net.SocketException | RuntimeException e) {
            return Set.copyOf(out);
        }
        return Set.copyOf(out);
    }

    /**
     * An IP address literal in one form, so that two spellings compare equal: {@code [FE80::1%en0]} and
     * {@code fe80:0:0:0:0:0:0:1} both give {@code fe80:0:0:0:0:0:0:1}, {@code 192.168.1.20} stays; null for anything
     * that is no IP address literal (never looked up in DNS).
     */
    public static @Nullable String address(@Nullable String literal) {
        if (literal == null) return null;
        String a = literal.strip().toLowerCase(Locale.ROOT);
        if (a.startsWith("[") && a.endsWith("]")) a = a.substring(1, a.length() - 1);
        int zone = a.indexOf('%');
        if (zone >= 0) a = a.substring(0, zone);
        boolean v4 = a.matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
        boolean v6 = a.matches("[0-9a-f:.]*:[0-9a-f:.]*");
        if (v4) {
            StringBuilder b = new StringBuilder();
            for (String octet : a.split("\\.")) {
                int n = Integer.parseInt(octet);
                if (n > 255) return null;
                b.append(b.isEmpty() ? "" : ".").append(n);
            }
            return b.toString();
        }
        if (!v6) return null;
        try {
            // with a colon, InetAddress parses it as a literal or refuses it, never asking DNS
            return InetAddress.getByName(a).getHostAddress().toLowerCase(Locale.ROOT);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The names a guard accepts for {@code names}: each in lower case and without a trailing dot, with
     * {@code .local} removed where it ends so and added where it has no dot ({@code MaxxBook.local} and
     * {@code maxxbook} both give {@code maxxbook, maxxbook.local}); blanks, names that are no host names, IP addresses
     * and loopback names left out.
     */
    public static Set<String> variants(Collection<String> names) {
        Set<String> out = new LinkedHashSet<>();
        for (String raw : names) {
            if (raw == null) continue;
            String n = raw.strip().toLowerCase(Locale.ROOT);
            while (n.endsWith(".")) n = n.substring(0, n.length() - 1);
            if (n.isEmpty() || !n.matches("[a-z0-9_]([a-z0-9_.-]*[a-z0-9_])?") || n.contains("..")) continue;
            if (CrossSiteGuard.isIpLiteral(n) || CrossSiteGuard.isLoopbackName(n)) continue;
            out.add(n);
            if (n.endsWith(".local")) out.add(n.substring(0, n.length() - ".local".length()));
            else if (n.indexOf('.') < 0) out.add(n + ".local");
        }
        out.removeIf(String::isEmpty);
        return Set.copyOf(out);
    }
}
