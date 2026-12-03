package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.p2p.*;
import cfucli.warren.wormhole.transit.*;

/**
 * One generation of L2 connection attempts: a TCP listener, outbound dials to the peer's hints (relays after a delay),
 * QUIC with hole punching when both ends are warren, the prologue + Noise + KCM handshake on each, and the choice of
 * exactly one winner.
 */
final class Generation implements Closeable {
    static final byte[] LEADER = ascii("Magic-Wormhole Dilation Handshake v1 Leader\n\n"),
        FOLLOWER = ascii("Magic-Wormhole Dilation Handshake v1 Follower\n\n");
    static final Duration HANDSHAKE = Duration.ofSeconds(60);

    final Dilation owner;
    final boolean leader;
    final ServerSocket listener;
    final Set<Closeable> open = ConcurrentHashMap.newKeySet();
    final Set<HostPort> dialled = ConcurrentHashMap.newKeySet();
    final Race race = new Race();
    final GenerationQuic quic;
    volatile boolean finished;

    Generation(Dilation owner, boolean leader, boolean listen) throws IOException {
        this.owner = owner;
        this.leader = leader;
        this.listener = listen ? new ServerSocket(0, 50) : null;
        if (listener != null) open.add(listener);
        this.quic = owner.quicWithPeer ? new GenerationQuic(this) : null;
    }

    /** Publishes our hints and starts accepting; our own relay is dialled after the relay delay. */
    void start() {
        if (listener != null) Thread.ofVirtual().start(this::acceptLoop);
        owner.sendHints(Hints.hintList(listener == null ? 0 : listener.getLocalPort(), owner.relay));
        if (quic != null) quic.start();
        if (owner.relay != null) dial(owner.relay, true, owner.relayDelay);
    }

    void addHints(List<?> hints) {
        var theirs = new Hints();
        theirs.addHintList(hints);
        if (owner.direct) for (var hp : theirs.direct) dial(hp, false, Duration.ZERO);
        if (quic != null) quic.peer(QuicHints.parse(hints), owner.direct && !theirs.direct.isEmpty());
        for (var hp : theirs.relays) dial(hp, true, owner.direct || quic != null ? owner.relayDelay : Duration.ZERO);
    }

    void dial(HostPort hp, boolean relay, Duration delay) {
        if (!dialled.add(hp) || finished) return;
        var a = race.begin(relay ? Via.relay(Transport.TCP, hp, Relays.label(hp)) : Via.direct(Transport.TCP, hp));
        Thread.ofVirtual().start(() -> {
            var s = new Socket();
            open.add(s);
            try {
                Thread.sleep(delay);
                if (finished) throw new IOException("not needed");
                s.connect(new InetSocketAddress(hp.host(), hp.port()), 10_000);
                if (relay) {
                    s.setSoTimeout(60_000);
                    s.getOutputStream().write(new TransitKeys(owner.key).relayHandshakeBytes(owner.side));
                    s.getOutputStream().flush();
                    var ok = s.getInputStream().readNBytes(3);
                    if (!Arrays.equals(ok, ascii("ok\n"))) throw new IOException("relay refused");
                    s.setSoTimeout(0);
                }
                open.remove(s);
                handshake(Pipe.of(s, a.via()), a);
            } catch (Exception e) {
                race.failed(a, e);
                quietly(s);
            }
        });
    }

    void acceptLoop() {
        while (!finished) {
            try {
                var s = listener.accept();
                var a = race.begin(Via.direct(Transport.TCP, (InetSocketAddress) s.getRemoteSocketAddress(), true));
                Thread.ofVirtual().start(() -> {
                    try {
                        handshake(Pipe.of(s, a.via()), a);
                    } catch (Exception e) {
                        race.failed(a, e);
                        quietly(s);
                    }
                });
            } catch (IOException e) {
                return;
            }
        }
    }

    /** For pipes that arrive from elsewhere (QUIC): the handshake on its own thread, failures recorded. */
    void handshakeQuietly(Pipe pipe, Attempt a) {
        Thread.ofVirtual().start(() -> {
            try {
                handshake(pipe, a);
            } catch (Exception e) {
                race.failed(a, e);
                pipe.close();
            }
        });
    }

    void handshake(Pipe pipe, Attempt a) throws Exception {
        open.add(pipe);
        if (finished) throw new IOException("another connection won");
        var done = new CompletableFuture<Void>();
        pipe.closeUnlessDone(done, HANDSHAKE);
        var in = new DataInputStream(pipe.in());
        var out = pipe.out();
        out.write(leader ? LEADER : FOLLOWER);
        out.flush();
        var expected = leader ? FOLLOWER : LEADER;
        if (!Arrays.equals(expected, in.readNBytes(expected.length))) throw new IOException("bad prologue");
        var noise = new Noise(leader, owner.key);
        if (leader) {
            Link.writeFrame(out, noise.writeHandshake(new byte[0]));
            out.flush();
            noise.readHandshake(Link.readFrame(in));
        } else {
            noise.readHandshake(Link.readFrame(in));
            Link.writeFrame(out, noise.writeHandshake(new byte[0]));
            Link.writeFrame(out, Link.encrypt(noise, Rec.kcm().encode()));
            out.flush();
        }
        if (Rec.parse(Link.decrypt(noise, Link.readFrame(in))).type != Rec.KCM) throw new IOException("expected KCM");
        var link = new Link(pipe, in, noise);
        synchronized (this) {
            if (finished) {
                race.workedButLost(a);
                throw new IOException("another connection won");
            }
            if (leader) link.sendNow(Rec.kcm());
            finished = true;
            race.won(a);
            open.remove(pipe);
        }
        done.complete(null);
        close();
        owner.connected(this, link);
    }

    @Override
    public void close() {
        finished = true;
        for (var c : open) quietly(c);
        open.clear();
        race.settle();
    }

    static void quietly(Closeable c) {
        try { c.close(); } catch (IOException ignored) {}
    }

    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
}
