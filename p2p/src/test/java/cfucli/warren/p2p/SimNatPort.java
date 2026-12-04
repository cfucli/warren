package cfucli.warren.p2p;

import module java.base;

/** One mapping of a {@link SimNat}: a real socket on 127.0.0.1 and the destinations the inside socket has sent to through it. */
final class SimNatPort implements Closeable {
    final SimNat nat;
    final QueueSocket inside;
    final DatagramSocket outside;
    final Set<InetSocketAddress> sentTo = ConcurrentHashMap.newKeySet();

    SimNatPort(SimNat nat, QueueSocket inside) throws SocketException {
        this.nat = nat;
        this.inside = inside;
        this.outside = bind(nat);
        Thread.ofPlatform().daemon().name("nat " + outside.getLocalPort()).start(this::inbound);
    }

    static DatagramSocket bind(SimNat nat) throws SocketException {
        while (true) {
            var port = nat.nextExternal.getAndIncrement();
            if (port > nat.high) throw new SocketException("simulated NAT out of ports");
            try {
                return new DatagramSocket(port, InetAddress.getLoopbackAddress());
            } catch (BindException ignored) {}
        }
    }

    static SimNatPort open(SimNat nat, QueueSocket inside) {
        try {
            return new SimNatPort(nat, inside);
        } catch (SocketException e) {
            throw new UncheckedIOException(e);
        }
    }

    void send(DatagramPacket p, InetSocketAddress to) throws IOException {
        sentTo.add(to);
        outside.send(new DatagramPacket(p.getData(), p.getOffset(), p.getLength(), to));
    }

    void inbound() {
        var buf = new byte[65536];
        var p = new DatagramPacket(buf, buf.length);
        while (!outside.isClosed()) {
            try {
                p.setLength(buf.length);
                outside.receive(p);
                var from = (InetSocketAddress) p.getSocketAddress();
                if (nat.admits(sentTo, from) && !inside.isClosed()) inside.deliver(buf, 0, p.getLength(), from);
            } catch (IOException e) {
                if (outside.isClosed()) return;
            }
        }
    }

    @Override
    public void close() { outside.close(); }
}
