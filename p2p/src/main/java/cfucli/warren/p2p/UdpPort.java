package cfucli.warren.p2p;

import module java.base;

/**
 * One UDP socket shared by STUN and any number of QUIC endpoints, each seeing only the datagrams of one remote
 * address ({@link #view}). Datagrams from a remote without a view go to {@link #onNewRemote}, if set, which may
 * create one (a QUIC server per client address); anything else is dropped.
 */
public final class UdpPort implements Closeable {
    public interface NewRemote { void arrived(UdpPort port, InetSocketAddress remote, byte[] first); }

    final DatagramSocket socket;
    final Map<InetSocketAddress, QueueSocket> views = new ConcurrentHashMap<>();
    final Map<String, CompletableFuture<InetSocketAddress>> stunWaiting = new ConcurrentHashMap<>();
    final InetSocketAddress local;
    final AtomicInteger users = new AtomicInteger(1);
    volatile NewRemote onNewRemote;
    volatile boolean closed;

    public UdpPort(DatagramSocket socket) {
        this.socket = socket;
        this.local = new InetSocketAddress(socket.getLocalAddress(), socket.getLocalPort());
        Thread.ofPlatform().daemon().name("udp " + local.getPort()).start(this::readLoop);
    }

    /** A real socket on every interface (IPv4 and IPv6), on a port the system picks. */
    public static UdpPort open() throws IOException { return new UdpPort(UdpSockets.SYSTEM.open()); }

    /** One more user (a pipe on one of its views); the socket closes when the last one releases it. */
    public UdpPort retain() {
        users.incrementAndGet();
        return this;
    }

    public void release() { if (users.decrementAndGet() <= 0) close(); }

    public int port() { return local.getPort(); }

    public UdpPort onNewRemote(NewRemote r) {
        onNewRemote = r;
        return this;
    }

    public QueueSocket view(InetSocketAddress remote) throws SocketException {
        var key = normal(remote);
        var existing = views.get(key);
        if (existing != null && !existing.isClosed()) return existing;
        var v = new QueueSocket(local, p -> socket.send(p)).onClose(() -> views.remove(key));
        views.put(key, v);
        return v;
    }

    public void send(byte[] data, InetSocketAddress to) throws IOException {
        socket.send(new DatagramPacket(data, data.length, to));
    }

    /** Asks a STUN server what this socket looks like from outside; retransmits as RFC 8489 says, giving up at the timeout. */
    public InetSocketAddress stun(InetSocketAddress server, Duration timeout) throws IOException, InterruptedException {
        var txid = Stun.newTransactionId();
        var key = HexFormat.of().formatHex(txid);
        var answer = new CompletableFuture<InetSocketAddress>();
        stunWaiting.put(key, answer);
        try {
            var deadline = System.nanoTime() + timeout.toNanos();
            for (long wait = 250; System.nanoTime() < deadline; wait = Math.min(wait * 2, 2000)) {
                send(Stun.request(txid), server);
                try {
                    return answer.get(Math.min(wait, Math.max(1, (deadline - System.nanoTime()) / 1_000_000)), TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    // send again
                } catch (ExecutionException e) {
                    throw new IOException(e.getCause());
                }
            }
            throw new SocketTimeoutException("no answer from STUN server " + server);
        } finally {
            stunWaiting.remove(key);
        }
    }

    void readLoop() {
        var buf = new byte[65536];
        var p = new DatagramPacket(buf, buf.length);
        while (!closed) {
            try {
                p.setLength(buf.length);
                socket.receive(p);
                dispatch(buf, p.getLength(), (InetSocketAddress) p.getSocketAddress());
            } catch (IOException e) {
                if (closed || socket.isClosed()) return;
            } catch (RuntimeException e) {
                // a bad datagram must not stop the port
            }
        }
    }

    void dispatch(byte[] buf, int len, InetSocketAddress from) {
        if (Stun.isStun(buf, 0, len)) {
            if (len >= 20) {
                var waiting = stunWaiting.get(HexFormat.of().formatHex(buf, 8, 20));
                if (waiting != null) {
                    var mapped = Stun.parse(buf, 0, len, Arrays.copyOfRange(buf, 8, 20));
                    if (mapped != null) waiting.complete(mapped);
                }
            }
            return;
        }
        var key = normal(from);
        var v = views.get(key);
        if (v != null) { v.deliver(buf, 0, len, from); return; }
        var handler = onNewRemote;
        if (handler != null) handler.arrived(this, key, Arrays.copyOf(buf, len));
    }

    /** IPv4 addresses seen through a dual-stack socket arrive as ::ffff:a.b.c.d; one key for both forms. */
    static InetSocketAddress normal(InetSocketAddress a) {
        var addr = a.getAddress();
        if (addr instanceof Inet6Address v6) {
            var b = v6.getAddress();
            var mapped = true;
            for (int i = 0; i < 10; i++) mapped &= b[i] == 0;
            if (mapped && b[10] == (byte) 0xff && b[11] == (byte) 0xff) {
                try {
                    return new InetSocketAddress(InetAddress.getByAddress(Arrays.copyOfRange(b, 12, 16)), a.getPort());
                } catch (UnknownHostException ignored) {}
            }
        }
        return a;
    }

    @Override
    public void close() {
        closed = true;
        for (var v : List.copyOf(views.values())) v.close();
        socket.close();
    }
}
