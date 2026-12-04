package com.mentalfrostbyte.jello.relay;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Who may take over the session through the embedded relay. This machine always may - a second client beside
 * the host connects that way - and any other device only once the host has allowed its address.
 *
 * <p>Allowed addresses are kept in memory, for as long as the proxy runs.</p>
 */
public final class RelayAccess {

    /** The most devices kept waiting for an answer; the oldest makes room for a new one. */
    static final int PENDING_MAX = 8;
    /** How long a device that keeps retrying waits before the host is told about it again. */
    static final long REMIND_MILLIS = 30_000L;

    public enum Verdict {
        ADMITTED,
        /** Refused, and the host should be asked about it now. */
        ASK_HOST,
        /** Refused; the host was asked a moment ago. */
        STILL_WAITING
    }

    /** A refused device: its address, and the player name it claimed, reduced to name characters. */
    public record Request(String address, String name) {
    }

    private record Waiting(Request request, long toldAtMillis) {
    }

    private final Set<String> allowed = new LinkedHashSet<>();
    private final Map<String, Waiting> waiting = new LinkedHashMap<>();

    /**
     * Whether a connection comes from the host's own machine: over loopback, or from the very address it
     * connected to (which is what happens when the LAN list entry for one's own relay is joined). A port
     * forwarder running on this machine looks the same, and is trusted like any other local program.
     */
    public static boolean isSameMachine(final @Nullable SocketAddress remote, final @Nullable SocketAddress local) {
        if (!(remote instanceof InetSocketAddress peer) || peer.getAddress() == null) {
            return false;
        }
        if (peer.getAddress().isLoopbackAddress()) {
            return true;
        }
        return local instanceof InetSocketAddress own && peer.getAddress().equals(own.getAddress());
    }

    /** The literal IP address in {@code text} in its canonical form, or null; never looks a name up. */
    public static @Nullable String canonicalAddress(final @Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return InetAddress.ofLiteral(text.trim()).getHostAddress();
        } catch (final IllegalArgumentException notAnAddress) {
            return null;
        }
    }

    public synchronized Verdict check(
        final @Nullable SocketAddress remote,
        final @Nullable SocketAddress local,
        final @Nullable String claimedName,
        final long nowMillis
    ) {
        if (isSameMachine(remote, local)) {
            return Verdict.ADMITTED;
        }
        if (!(remote instanceof InetSocketAddress peer) || peer.getAddress() == null) {
            return Verdict.STILL_WAITING;
        }
        String address = peer.getAddress().getHostAddress();
        if (this.allowed.contains(address)) {
            return Verdict.ADMITTED;
        }
        Waiting earlier = this.waiting.get(address);
        boolean tell = earlier == null || nowMillis - earlier.toldAtMillis() >= REMIND_MILLIS;
        if (earlier == null && this.waiting.size() >= PENDING_MAX) {
            this.waiting.remove(this.waiting.keySet().iterator().next());
        }
        this.waiting.put(address, new Waiting(
            new Request(address, displayName(claimedName)), tell ? nowMillis : earlier.toldAtMillis()));
        return tell ? Verdict.ASK_HOST : Verdict.STILL_WAITING;
    }

    /**
     * Allows {@code address}, or - given null - the only device that is waiting. Returns the allowed address,
     * or null when the text is no IP address or there is not exactly one device to pick.
     */
    public synchronized @Nullable String allow(final @Nullable String address) {
        String chosen;
        if (address == null) {
            if (this.waiting.size() != 1) {
                return null;
            }
            chosen = this.waiting.keySet().iterator().next();
        } else {
            chosen = this.waiting.containsKey(address.trim()) ? address.trim() : canonicalAddress(address);
        }
        if (chosen == null) {
            return null;
        }
        this.waiting.remove(chosen);
        this.allowed.add(chosen);
        return chosen;
    }

    /** Forgets {@code address}, allowed or waiting. False when it was neither. */
    public synchronized boolean deny(final String address) {
        String chosen = address.trim();
        if (!this.allowed.contains(chosen) && !this.waiting.containsKey(chosen)) {
            String canonical = canonicalAddress(chosen);
            if (canonical == null) {
                return false;
            }
            chosen = canonical;
        }
        boolean wasAllowed = this.allowed.remove(chosen);
        boolean wasWaiting = this.waiting.remove(chosen) != null;
        return wasAllowed || wasWaiting;
    }

    public synchronized List<Request> pending() {
        List<Request> requests = new ArrayList<>(this.waiting.size());
        for (Waiting entry : this.waiting.values()) {
            requests.add(entry.request());
        }
        return requests;
    }

    public synchronized List<String> allowed() {
        return List.copyOf(this.allowed);
    }

    public synchronized void clear() {
        this.allowed.clear();
        this.waiting.clear();
    }

    /** The claimed name comes from an unknown device and ends up in the host's chat. */
    static String displayName(final @Nullable String claimed) {
        if (claimed == null) {
            return "?";
        }
        StringBuilder kept = new StringBuilder(16);
        for (int i = 0; i < claimed.length() && kept.length() < 16; i++) {
            char c = claimed.charAt(i);
            if (c == '_' || c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') {
                kept.append(c);
            }
        }
        return kept.isEmpty() ? "?" : kept.toString();
    }
}
