package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.wormhole.WormholeException;
import cfucli.warren.wormhole.crypto.SecretBox;
import cfucli.warren.wormhole.session.Channel;
import cfucli.warren.p2p.*;

import static cfucli.warren.wormhole.json.Json.*;

/**
 * A dilated wormhole (protocol version "ged", compatible with the Python implementation): a durable connection
 * that is rebuilt whenever it breaks, carrying any number of {@link Subchannel}s. The mailbox stays open as the
 * control path for as long as this lives.
 */
public final class Dilation implements Closeable {
    static final long PING_EVERY = 30_000;

    final Channel channel;
    final byte[] key;
    final String side = HexFormat.of().formatHex(SecretBox.random(8));
    final Consumer<String> notices;
    final Streams streams = new Streams();
    final Map<Integer, Subchannel> subchannels = new ConcurrentHashMap<>();
    final Map<String, BlockingQueue<Subchannel>> incoming = new ConcurrentHashMap<>();
    final CompletableFuture<Boolean> role = new CompletableFuture<>();
    final CompletableFuture<Void> firstConnection = new CompletableFuture<>();
    final List<Race> races = new CopyOnWriteArrayList<>();
    final DilationPaths paths = new DilationPaths();
    Generation generation, upgrader;
    Link link, last;
    int nextScid, generations;
    boolean awaitingReconnecting;
    volatile boolean stopped;

    public Dilation(Channel channel, HostPort relay, boolean direct, Duration relayDelay, Consumer<String> notices) {
        this.channel = channel;
        this.key = channel.deriveKey("dilation-v1");
        paths.relay(relay, relayDelay).direct(direct);
        this.notices = notices == null ? n -> {} : notices;
    }

    /** How to reach the peer; set before {@link #start}. */
    public DilationPaths paths() { return paths; }

    public Dilation start() throws WormholeException, InterruptedException {
        paths.peer(channel.peerVersions());
        channel.sendDilate(obj("type", "please", "side", side, "use-version", Abilities.VERSIONS.getFirst()));
        Thread.ofVirtual().name("dilation control").start(this::controlLoop);
        return this;
    }

    void controlLoop() {
        try {
            while (!stopped) Control.handle(this, channel.receiveDilate());
        } catch (Exception e) {
            if (!stopped) notices.accept("dilation control stopped: " + e.getMessage());
            role.completeExceptionally(e);
            firstConnection.completeExceptionally(e);
        }
    }

    boolean leader() { return role.getNow(false); }

    void newGeneration() throws IOException {
        if (stopped) return;
        if (upgrader != null) { upgrader.close(); upgrader = null; }
        generations++;
        generation = new Generation(this, leader(), paths.direct);
        races.add(generation.race);
        generation.start();
        if (generations > 1) notices.accept("dilation: connecting again (generation " + generations + ")");
        if (paths.retry != null && leader()) {
            var g = generation;
            Thread.ofVirtual().name("dilation retry").start(() -> retryIfStuck(g));
        }
    }

    void retryIfStuck(Generation g) {
        try {
            Thread.sleep(paths.retry);
        } catch (InterruptedException e) {
            return;
        }
        synchronized (this) {
            if (g != generation || link != null || stopped) return;
            g.close();
            generation = null;
            awaitingReconnecting = true;
            notices.accept("dilation: no connection after " + paths.retry.toSeconds() + " s, trying again");
            try {
                channel.sendDilate(obj("type", "reconnect"));
            } catch (WormholeException e) {
                notices.accept("dilation: could not ask for a reconnect: " + e.getMessage());
            }
        }
    }

    void sendHints(List<Object> hints) {
        try {
            channel.sendDilate(obj("type", "connection-hints", "hints", hints));
        } catch (WormholeException e) {
            notices.accept("dilation: could not send hints: " + e.getMessage());
        }
    }

    synchronized void connected(Generation g, Link l) {
        if (g != generation || stopped) { l.close(); return; }
        generation = null;
        if (g.upgrading) upgrader = g;
        Control.use(this, l);
        firstConnection.complete(null);
        notices.accept("dilated: " + l.description + (leader() ? " (leader)" : " (follower)"));
    }

    /** Opens a subchannel for the named subprotocol; the peer must {@link #accept} the same name. */
    public Subchannel open(String subprotocol) throws IOException, InterruptedException {
        awaitRole();
        int scid;
        synchronized (this) {
            scid = nextScid;
            nextScid += 2;
        }
        var sc = new Subchannel(this, scid, subprotocol);
        subchannels.put(scid, sc);
        sendRecord(Rec.OPEN, scid, subprotocol.getBytes(StandardCharsets.UTF_8));
        return sc;
    }

    /** The next subchannel the peer opens for this subprotocol (OPENs that arrive before this call wait for it). */
    public Subchannel accept(String subprotocol) throws InterruptedException { return queueFor(subprotocol).take(); }

    public Subchannel accept(String subprotocol, Duration timeout) throws InterruptedException {
        return queueFor(subprotocol).poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    BlockingQueue<Subchannel> queueFor(String subprotocol) { return incoming.computeIfAbsent(subprotocol, k -> new LinkedBlockingQueue<>()); }

    public void awaitConnected(Duration timeout) throws WormholeException, InterruptedException {
        try {
            firstConnection.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new WormholeException("dilation: no connection to the peer within " + timeout.toSeconds() + " s; tried: " + attempts());
        } catch (ExecutionException e) {
            throw new WormholeException("dilation failed: " + e.getCause().getMessage());
        }
    }

    void awaitRole() throws IOException, InterruptedException {
        try {
            role.get();
        } catch (ExecutionException e) {
            throw new WormholeException("dilation failed: " + e.getCause().getMessage());
        }
    }

    void sendRecord(byte type, int scid, byte[] body) throws IOException, InterruptedException { streams.send(type, scid, body); }

    void forget(int scid) { subchannels.remove(scid); }

    /** The connection in use, or the last one when none is up right now. */
    public synchronized String connection() { return link != null ? link.description : last == null ? null : last.description; }

    /** True while a connection to the peer is up (false between a drop and the next generation). */
    public synchronized boolean connected() { return link != null; }

    public synchronized Via via() { return link != null ? link.via : last == null ? null : last.via; }

    /** Every connection tried, generation by generation, and what became of each. */
    public String attempts() {
        var out = new StringJoiner(" | ");
        for (int i = 0; i < races.size(); i++) out.add("generation " + (i + 1) + ": " + races.get(i).summary());
        return out.toString();
    }

    public int generations() { return generations; }

    /** Each generation's race: every path tried, how, and what became of it. */
    public List<Race> races() { return List.copyOf(races); }

    /** True once every record we sent has been acknowledged by the peer. */
    public boolean flushed() { return streams.idle(); }

    /** Drops the current connection without stopping (for tests): the Leader then builds a new one. */
    public synchronized void dropConnection() { if (link != null) link.close(); }

    @Override
    public synchronized void close() {
        stopped = true;
        streams.stop();
        if (link != null) link.close();
        if (generation != null) generation.close();
        if (upgrader != null) upgrader.close();
        paths.close();
    }
}
