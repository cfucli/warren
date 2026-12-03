package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.wormhole.WormholeException;

import static cfucli.warren.wormhole.json.Json.*;

/** Dilation's L1 messages through the mailbox (please, connection-hints, reconnect, reconnecting) and what a lost connection starts. */
final class Control {
    private Control() {}

    static void handle(Dilation d, Map<String, Object> m) throws IOException {
        synchronized (d) {
            switch (String.valueOf(m.get("type"))) {
                case "please" -> {
                    if (d.role.isDone()) return;
                    var theirs = str(m, "side");
                    if (d.side.equals(theirs)) throw new WormholeException("dilation: both sides chose the same side (reflection?)");
                    var leader = d.side.compareTo(theirs) > 0;
                    d.nextScid = leader ? 1 : 2;
                    d.role.complete(leader);
                    d.newGeneration();
                }
                case "connection-hints" -> {
                    var g = d.generation != null ? d.generation : d.upgrader;
                    if (g != null) g.addHints(list(m, "hints"));
                }
                case "reconnect" -> {
                    if (d.leader()) return;
                    if (d.link != null) { var l = d.link; d.link = null; d.streams.use(null); l.close(); }
                    if (d.generation != null) d.generation.close();
                    d.channel.sendDilate(obj("type", "reconnecting"));
                    d.newGeneration();
                }
                case "reconnecting" -> {
                    if (!d.leader() || !d.awaitingReconnecting) return;
                    d.awaitingReconnecting = false;
                    d.newGeneration();
                }
                default -> {}
            }
        }
    }

    /** A better path than the relay came up in the same generation: move to it; unacknowledged records go again on it. */
    static void upgraded(Dilation d, Generation g, Link l) {
        synchronized (d) {
            if (g != d.upgrader || d.stopped) { l.close(); return; }
            d.upgrader = null;
            var old = d.link;
            use(d, l);
            if (old != null) old.close();
            d.notices.accept("dilation: better path, now " + l.description + (old == null ? "" : " (was " + old.description + ")"));
        }
    }

    /** Makes this link the one in use: its writer, the re-sending of unacknowledged records, its reader and keepalive. */
    static void use(Dilation d, Link l) {
        d.link = d.last = l;
        l.start(x -> lost(d, x));
        d.streams.use(l);
        Thread.ofPlatform().daemon().name("dilation reader").start(() -> Records.readLoop(d, l));
        if (d.leader()) Thread.ofVirtual().name("dilation keepalive").start(() -> Records.keepAlive(d, l));
    }

    /** The Leader asks for a new generation; the Follower waits to be asked. */
    static void lost(Dilation d, Link l) {
        synchronized (d) {
            if (l != d.link) return;
            d.link = null;
            d.streams.use(null);
            if (d.stopped) return;
            d.notices.accept("dilation: connection lost (" + l.description + ")");
            if (!d.leader()) return;
            d.awaitingReconnecting = true;
            try {
                d.channel.sendDilate(obj("type", "reconnect"));
            } catch (WormholeException e) {
                d.notices.accept("dilation: could not ask for a reconnect: " + e.getMessage());
            }
        }
    }
}
