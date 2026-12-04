package cfucli.warren.p2p;

import module java.base;

/** A STUN server on 127.0.0.1 for tests: answers every binding request with the address it came from. */
public final class StunServer implements Closeable {
    final DatagramSocket socket;
    final ServerSocket tcp;

    public StunServer() throws SocketException {
        socket = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        Thread.ofPlatform().daemon().name("stun " + socket.getLocalPort()).start(this::serve);
        try {
            tcp = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new SocketException(e.getMessage());
        }
        Thread.ofVirtual().name("stun tcp").start(this::serveTcp);
    }

    public HostPort address() { return new HostPort("127.0.0.1", socket.getLocalPort()); }

    /** The same service over TCP (RFC 8489 allows it; a few public servers offer it). */
    public HostPort tcpAddress() { return new HostPort("127.0.0.1", tcp.getLocalPort()); }

    void serveTcp() {
        while (!tcp.isClosed()) {
            try {
                var s = tcp.accept();
                Thread.ofVirtual().start(() -> {
                    try (s) {
                        var req = s.getInputStream().readNBytes(20);
                        var txid = Stun.bindingRequestId(req, 0, req.length);
                        if (txid != null) s.getOutputStream().write(Stun.response(txid, (InetSocketAddress) s.getRemoteSocketAddress()));
                        s.getInputStream().read();
                    } catch (IOException ignored) {}
                });
            } catch (IOException e) {
                return;
            }
        }
    }

    void serve() {
        var buf = new byte[1500];
        var p = new DatagramPacket(buf, buf.length);
        while (!socket.isClosed()) {
            try {
                p.setLength(buf.length);
                socket.receive(p);
                var txid = Stun.bindingRequestId(buf, 0, p.getLength());
                if (txid == null) continue;
                var answer = Stun.response(txid, (InetSocketAddress) p.getSocketAddress());
                socket.send(new DatagramPacket(answer, answer.length, p.getSocketAddress()));
            } catch (IOException e) {
                if (socket.isClosed()) return;
            }
        }
    }

    @Override
    public void close() {
        socket.close();
        try { tcp.close(); } catch (IOException ignored) {}
    }
}
