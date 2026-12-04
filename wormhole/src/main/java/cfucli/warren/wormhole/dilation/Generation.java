package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.p2p.*;

/**
 * One generation of L2 connection attempts (TCP direct and relays, QUIC with hole punching when both ends are warren),
 * the prologue + Noise + KCM handshake on each, and the choice of exactly one winner. When a relay wins and the peer
 * is warren too, the other attempts carry on for {@link #UPGRADE_WINDOW}: the first of them to complete the
 * handshake replaces the relay (the Leader's KCM on it is the signal).
 */
final class Generation implements Closeable {
    static final byte[] LEADER = ascii("Magic-Wormhole Dilation Handshake v1 Leader\n\n"),
        FOLLOWER = ascii("Magic-Wormhole Dilation Handshake v1 Follower\n\n");
    static final Duration HANDSHAKE = Duration.ofSeconds(60), UPGRADE_WINDOW = Duration.ofSeconds(30);

    final Dilation owner;
    final boolean leader;
    final Set<Closeable> open = ConcurrentHashMap.newKeySet();
    final Race race = new Race();
    final GenerationTcp tcp;
    final GenerationQuic quic;
    final GenerationTcpPunch tcpPunch;
    volatile boolean finished, upgrading, closed;

    Generation(Dilation owner, boolean leader, boolean listen) throws IOException {
        this.owner = owner;
        this.leader = leader;
        this.tcp = new GenerationTcp(this, listen);
        this.quic = owner.paths.quicWithPeer ? new GenerationQuic(this) : null;
        this.tcpPunch = owner.paths.tcpPunchWithPeer ? new GenerationTcpPunch(this) : null;
    }

    void start() {
        tcp.start();
        if (quic != null) quic.start();
        if (tcpPunch != null) tcpPunch.start();
    }

    void addHints(List<?> hints) {
        tcp.addHints(hints);
        if (quic != null) quic.peer(QuicHints.parse(hints), owner.paths.direct && tcp.peerOffersDirect);
        if (tcpPunch != null) tcpPunch.peer(hints);
    }

    /** Whether an attempt of this kind is still worth making: before a winner, or a non-relay one while upgrading. */
    boolean wanted(boolean relay) { return !closed && (!finished || (upgrading && !relay)); }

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
        var relay = a.via().route() == Route.RELAY;
        open.add(pipe);
        if (!wanted(relay)) throw new IOException("another connection won");
        var done = new CompletableFuture<Void>();
        pipe.closeUnlessDone(done, HANDSHAKE);
        var in = new DataInputStream(pipe.in());
        var noise = exchange(pipe, in);
        var link = new Link(pipe, in, noise);
        boolean upgrade;
        synchronized (this) {
            upgrade = finished && upgrading && !relay && !closed;
            if (finished && !upgrade) {
                race.workedButLost(a);
                throw new IOException("another connection won");
            }
            if (leader) link.sendNow(Rec.kcm());
            if (upgrade) race.upgraded(a);
            else race.won(a);
            finished = true;
            upgrading = !upgrade && relay && owner.paths.upgradeWithPeer;
            open.remove(pipe);
        }
        done.complete(null);
        if (upgrade) {
            close();
            Control.upgraded(owner, this, link);
            return;
        }
        if (upgrading) Thread.ofVirtual().start(this::closeAfterWindow);
        else close();
        owner.connected(this, link);
    }

    /** Prologue, Noise NNpsk0, and the Follower's KCM; then the Leader's KCM is read (the Leader's own is sent on winning). */
    Noise exchange(Pipe pipe, DataInputStream in) throws Exception {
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
        return noise;
    }

    void closeAfterWindow() {
        try {
            Thread.sleep(UPGRADE_WINDOW);
        } catch (InterruptedException ignored) {}
        close();
    }

    @Override
    public void close() {
        finished = true;
        upgrading = false;
        closed = true;
        for (var c : open) quietly(c);
        open.clear();
        race.settle();
    }

    static void quietly(Closeable c) {
        try { c.close(); } catch (IOException ignored) {}
    }

    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
}
