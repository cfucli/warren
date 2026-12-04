package cfucli.warren.p2p;

import module java.base;

/**
 * Birthday punching for the case plain punching cannot solve: one side's NAT maps per destination (symmetric), the
 * other's does not. The symmetric side draws in a {@link Lottery} of many sockets aimed at the other's server port;
 * the other side probes the symmetric side's address on many ports from that server port. A probe that lands on one
 * of the lottery's mappings opens both NATs for that one pair of ports, and the lottery's socket dials QUIC through it.
 */
final class Birthday {
    static final Duration FOR = Duration.ofSeconds(20);
    static final int PROBES_PER_SECOND = 100, NEAR = 300;

    final QuicRendezvous r;
    final AtomicBoolean drawing = new AtomicBoolean(), probing = new AtomicBoolean();

    Birthday(QuicRendezvous r) { this.r = r; }

    /** Starts our part, if any, once we know the peer's candidates. */
    void consider(List<Candidate> theirs) {
        var peerServer = theirs.stream().filter(c -> Candidate.SERVER.equals(c.role()) && Candidate.SRFLX.equals(c.kind())
            && Candidate.INDEPENDENT.equals(c.mapping())).findFirst();
        if (r.clientSymmetric && peerServer.isPresent() && drawing.compareAndSet(false, true))
            Thread.ofVirtual().name("birthday draw").start(() -> draw(peerServer.get().address()));
        var peerSymmetric = theirs.stream().filter(c -> Candidate.SRFLX.equals(c.kind()) && Candidate.SYMMETRIC.equals(c.mapping())).toList();
        if (!r.serverSymmetric && r.serverHasSrflx() && !peerSymmetric.isEmpty() && probing.compareAndSet(false, true))
            Thread.ofVirtual().name("birthday probe").start(() -> probe(peerSymmetric));
    }

    void draw(InetSocketAddress target) {
        var attempt = r.race.begin(QuicRendezvous.punchedVia(target, false).method("birthday"));
        try (var lottery = new Lottery(r.sockets, target, Lottery.SOCKETS)) {
            var won = lottery.draw(FOR);
            if (won == null || r.closed) { r.race.failed(attempt, new IOException("no probe landed in " + FOR.toSeconds() + " s")); return; }
            var port = new UdpPort(won);
            try {
                var pipe = QuicDial.connect(port, target, r.alpn, attempt.via(), QuicRendezvous.DIAL_TIMEOUT);
                r.connected.accept(pipe, attempt);
            } finally {
                port.release();
            }
        } catch (Exception e) {
            r.race.failed(attempt, e);
        }
    }

    /** Ports near the ones the peer's NAT showed first (they are often handed out in order), then anywhere in range. */
    void probe(List<Candidate> peer) {
        var ip = peer.getFirst().address().getAddress();
        var seen = peer.stream().map(Candidate::port).toList();
        var rnd = new Random();
        var until = System.nanoTime() + FOR.toNanos();
        for (int i = 0; !r.closed && System.nanoTime() < until; i++) {
            var port = i < NEAR ? seen.get(i % seen.size()) + rnd.nextInt(-1000, 1001) : rnd.nextInt(r.probeLow, r.probeHigh + 1);
            if (port < r.probeLow || port > r.probeHigh) continue;
            try { r.server.send(Stun.request(Stun.newTransactionId()), new InetSocketAddress(ip, port)); } catch (IOException ignored) {}
            try { Thread.sleep(1000 / PROBES_PER_SECOND); } catch (InterruptedException e) { return; }
        }
    }
}
