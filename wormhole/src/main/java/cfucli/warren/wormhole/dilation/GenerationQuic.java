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
                var r = QuicRendezvous.open(g.owner.udpSockets, g.owner.stun, QuicHints.ALPN, g.race, g::handshakeQuietly);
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
            } catch (IOException e) {
                g.owner.notices.accept("quic unavailable: " + e.getMessage());
            }
        });
    }

    void peer(List<Candidate> theirs, boolean tcpDirectToo) {
        if (theirs.isEmpty()) return;
        var delay = tcpDirectToo ? g.owner.quicDelay : Duration.ZERO;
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
