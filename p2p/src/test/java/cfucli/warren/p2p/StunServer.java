package cfucli.warren.p2p;

import module java.base;

/** A STUN server on 127.0.0.1 for tests: answers every binding request with the address it came from. */
public final class StunServer implements Closeable {
    final DatagramSocket socket;

    public StunServer() throws SocketException {
        socket = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        Thread.ofPlatform().daemon().name("stun " + socket.getLocalPort()).start(this::serve);
    }

    public HostPort address() { return new HostPort("127.0.0.1", socket.getLocalPort()); }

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
    public void close() { socket.close(); }
}
