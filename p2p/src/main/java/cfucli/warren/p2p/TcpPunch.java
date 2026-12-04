package cfucli.warren.p2p;

import module java.base;

/**
 * TCP hole punching from one local port. A connection to a STUN server that answers over TCP stays open, so the
 * router keeps our mapping and we know its outside address; we listen on that port and, once the peer's mapping is
 * known, keep connecting to it from the same port (TCP simultaneous open when both SYNs cross). Every connection that
 * comes up goes to {@code connected} with its {@link Attempt}. Sharing the port needs SO_REUSEPORT on Linux and, in Java
 * on Windows, {@code -Dsun.net.useExclusiveBind=false} before the first socket is opened.
 */
public final class TcpPunch implements Closeable {
    public static final Duration PUNCH_FOR = Duration.ofSeconds(15), CONNECT = Duration.ofMillis(1500);

    final Socket keep;
    final ServerSocket listener;
    final int port;
    final InetSocketAddress mapped;
    final Race race;
    final BiConsumer<Pipe, Attempt> connected;
    final Set<Closeable> open = ConcurrentHashMap.newKeySet();
    volatile boolean closed;

    TcpPunch(HostPort stun, Race race, BiConsumer<Pipe, Attempt> connected) throws IOException {
        this.race = race;
        this.connected = connected;
        keep = new Socket();
        try {
            reuse(keep);
            keep.bind(new InetSocketAddress(0));
            keep.connect(new InetSocketAddress(stun.host(), stun.port()), 3000);
            port = keep.getLocalPort();
            mapped = query(keep);
            listener = new ServerSocket();
            listener.setReuseAddress(true);
            if (listener.supportedOptions().contains(StandardSocketOptions.SO_REUSEPORT)) listener.setOption(StandardSocketOptions.SO_REUSEPORT, true);
            listener.bind(new InetSocketAddress(port));
        } catch (IOException e) {
            keep.close();
            throw e;
        }
        Thread.ofVirtual().name("tcp punch accept").start(this::acceptLoop);
    }

    /** Our mapping from the first STUN server (over TCP) that answers; throws when none does or the port cannot be shared. */
    public static TcpPunch open(List<HostPort> stunServers, Race race, BiConsumer<Pipe, Attempt> connected) throws IOException {
        var why = new IOException("no STUN server over TCP");
        for (var s : stunServers) {
            try {
                return new TcpPunch(s, race, connected);
            } catch (IOException e) {
                why = e;
            }
        }
        throw why;
    }

    public InetSocketAddress mapped() { return mapped; }

    /** Keeps connecting to the peer's mapping from our port, for {@link #PUNCH_FOR} or until closed. */
    public void punch(InetSocketAddress peer) {
        var a = race.begin(Via.direct(Transport.TCP, peer, false).route(Route.PUNCHED));
        Thread.ofVirtual().name("tcp punch").start(() -> {
            var deadline = System.nanoTime() + PUNCH_FOR.toNanos();
            IOException last = null;
            while (!closed && System.nanoTime() < deadline) {
                var s = new Socket();
                open.add(s);
                try {
                    reuse(s);
                    s.bind(new InetSocketAddress(port));
                    s.connect(peer, (int) CONNECT.toMillis());
                    open.remove(s);
                    connected.accept(Pipe.of(s, a.via()), a);
                    return;
                } catch (IOException e) {
                    last = e;
                    open.remove(s);
                    quietly(s);
                    try { Thread.sleep(150); } catch (InterruptedException ie) { return; }
                }
            }
            race.failed(a, last == null ? new IOException("stopped") : last);
        });
    }

    void acceptLoop() {
        while (!closed) {
            try {
                var s = listener.accept();
                var a = race.begin(Via.direct(Transport.TCP, (InetSocketAddress) s.getRemoteSocketAddress(), true).route(Route.PUNCHED));
                connected.accept(Pipe.of(s, a.via()), a);
            } catch (IOException e) {
                return;
            }
        }
    }

    static InetSocketAddress query(Socket s) throws IOException {
        s.setSoTimeout(3000);
        var txid = Stun.newTransactionId();
        s.getOutputStream().write(Stun.request(txid));
        var in = new DataInputStream(s.getInputStream());
        var head = in.readNBytes(20);
        if (head.length < 20) throw new IOException("STUN server closed the connection");
        var msg = ByteBuffer.allocate(20 + ((head[2] & 0xff) << 8 | head[3] & 0xff)).put(head);
        msg.put(in.readNBytes(msg.remaining()));
        var mapped = Stun.parse(msg.array(), 0, msg.capacity(), txid);
        if (mapped == null) throw new IOException("no mapped address in the STUN answer");
        s.setSoTimeout(0);
        return mapped;
    }

    static void reuse(Socket s) throws IOException {
        s.setReuseAddress(true);
        if (s.supportedOptions().contains(StandardSocketOptions.SO_REUSEPORT)) s.setOption(StandardSocketOptions.SO_REUSEPORT, true);
    }

    static void quietly(Closeable c) {
        try { c.close(); } catch (IOException ignored) {}
    }

    /** Stops punching and listening and lets the mapping go; connections already handed out stay open. */
    @Override
    public void close() {
        closed = true;
        quietly(listener);
        quietly(keep);
        for (var c : open) quietly(c);
    }
}
