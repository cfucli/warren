package cfucli.warren.p2p;

import module java.base;

/**
 * A NAT in a test: sockets "inside" it are {@link QueueSocket}s with a private address that exists nowhere; what they
 * send leaves through real sockets on 127.0.0.1 (the simulated internet), one per inside socket (endpoint-independent
 * mapping) or one per inside socket and destination (address-and-port-dependent, "symmetric"). What comes back is let
 * in by the filtering rule: from anyone, from addresses we sent to, or from exactly the address and port we sent to.
 * Datagrams to anything but 127.0.0.1 are dropped.
 */
public final class SimNat implements UdpSockets, Closeable {
    public enum Mapping { ENDPOINT_INDEPENDENT, ADDRESS_AND_PORT_DEPENDENT }

    public enum Filtering { ENDPOINT_INDEPENDENT, ADDRESS_DEPENDENT, ADDRESS_AND_PORT_DEPENDENT }

    static final AtomicInteger NEXT_NET = new AtomicInteger(1);

    final Mapping mapping;
    final Filtering filtering;
    final int net = NEXT_NET.getAndIncrement();
    final AtomicInteger nextPort = new AtomicInteger(40000);
    /** Outside ports come from this NAT's own range on 127.0.0.1, so a test can aim probes at it. */
    public final int low = 41000 + (net % 20) * 1000, high = low + 999;
    final AtomicInteger nextExternal = new AtomicInteger(low);
    final Map<String, SimNatPort> ports = new ConcurrentHashMap<>();
    volatile boolean closed;

    public SimNat(Mapping mapping, Filtering filtering) {
        this.mapping = mapping;
        this.filtering = filtering;
    }

    @Override
    public String toString() { return mapping.name().toLowerCase() + " mapping, " + filtering.name().toLowerCase() + " filtering"; }

    @Override
    public DatagramSocket open() throws IOException {
        var local = new InetSocketAddress(InetAddress.getByAddress(new byte[]{10, (byte) net, 0, 2}), nextPort.getAndIncrement());
        var inside = new QueueSocket[1];
        inside[0] = new QueueSocket(local, p -> outbound(inside[0], p));
        return inside[0];
    }

    void outbound(QueueSocket inside, DatagramPacket p) throws IOException {
        var to = (InetSocketAddress) p.getSocketAddress();
        if (closed || !to.getAddress().isLoopbackAddress()) return;
        var key = inside.getLocalPort() + (mapping == Mapping.ENDPOINT_INDEPENDENT ? "" : " " + to);
        var out = ports.computeIfAbsent(key, k -> SimNatPort.open(this, inside));
        out.send(p, to);
    }

    boolean admits(Set<InetSocketAddress> sentTo, InetSocketAddress from) {
        return switch (filtering) {
            case ENDPOINT_INDEPENDENT -> true;
            case ADDRESS_DEPENDENT -> sentTo.stream().anyMatch(a -> a.getAddress().equals(from.getAddress()));
            case ADDRESS_AND_PORT_DEPENDENT -> sentTo.contains(from);
        };
    }

    @Override
    public void close() {
        closed = true;
        for (var p : ports.values()) p.close();
    }
}
