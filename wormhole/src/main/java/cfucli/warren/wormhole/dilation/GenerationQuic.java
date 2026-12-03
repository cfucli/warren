package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.p2p.*;

/**
 * The QUIC part of one generation: our candidates are gathered in the background (STUN takes up to a second and a
 * half) and sent as a second {@code connection-hints} message; the peer's are kept until ours are ready. When the
 * peer also offered direct TCP, QUIC waits a little first, so that TCP (several times faster here) wins when both work.
 */
final class GenerationQuic {
    final Generation g;
    final List<Candidate> early = new ArrayList<>();
    QuicRendezvous rendezvous;

    GenerationQuic(Generation g) { this.g = g; }

    void start() {
        Thread.ofVirtual().name("dilation quic").start(() -> {
            try {
                var r = QuicRendezvous.open(g.owner.paths.udpSockets, g.owner.paths.stun, QuicHints.ALPN, g.race, g::handshakeQuietly);
                g.open.add(r);
                if (g.closed) { r.close(); return; }
                g.owner.notices.accept("quic candidates ready (" + r.nat() + ")");
                g.owner.sendHints(QuicHints.encode(r.candidates()));
                List<Candidate> waiting;
                synchronized (this) {
                    rendezvous = r;
                    waiting = List.copyOf(early);
                    early.clear();
                }
                if (!waiting.isEmpty()) r.peer(waiting);
                if (g.owner.paths.mapper != null) map(r);
            } catch (IOException e) {
                g.owner.notices.accept("quic unavailable: " + e.getMessage());
            }
        });
    }

    /** A port opened on the router for our QUIC server: one more server candidate, the one that also gets through a symmetric NAT. */
    void map(QuicRendezvous r) {
        var m = g.owner.paths.mapper.map(false, r.serverPort(), 3600);
        if (m == null || g.closed) return;
        g.owner.notices.accept("port mapped: " + m.describe());
        g.owner.sendHints(QuicHints.encode(List.of(Candidate.of(Candidate.SERVER, Candidate.MAPPED, m.external()))));
    }

    void peer(List<Candidate> theirs, boolean tcpDirectToo) {
        if (theirs.isEmpty()) return;
        var delay = tcpDirectToo ? g.owner.paths.quicDelay : Duration.ZERO;
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                return;
            }
            if (!g.wanted(false)) return;
            QuicRendezvous r;
            synchronized (this) {
                r = rendezvous;
                if (r == null) early.addAll(theirs);
            }
            if (r != null) r.peer(theirs);
        });
    }
}
