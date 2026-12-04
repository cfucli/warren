package cfucli.warren.wormhole.probe;

import module java.base;

/** A TCP forwarder on localhost whose open connections can go silent without closing: bytes are read and thrown
 *  away, nothing is reset, as when a laptop leaves the network. Connections made after {@link #stall} forward again. */
final class StallProxy implements Closeable {
    final int targetPort;
    final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    final AtomicInteger connections = new AtomicInteger();
    volatile int stalledBelow;

    StallProxy(int targetPort) throws IOException {
        this.targetPort = targetPort;
        Thread.ofVirtual().start(this::acceptLoop);
    }

    int port() { return server.getLocalPort(); }

    void stall() { stalledBelow = connections.get(); }

    void acceptLoop() {
        while (!server.isClosed()) {
            try {
                var client = server.accept();
                var upstream = new Socket(InetAddress.getLoopbackAddress(), targetPort);
                var n = connections.getAndIncrement();
                Thread.ofVirtual().start(() -> pump(client, upstream, n));
                Thread.ofVirtual().start(() -> pump(upstream, client, n));
            } catch (IOException e) {
                return;
            }
        }
    }

    void pump(Socket from, Socket to, int n) {
        var buf = new byte[16384];
        try {
            for (int r; (r = from.getInputStream().read(buf)) >= 0; ) {
                if (n >= stalledBelow) to.getOutputStream().write(buf, 0, r);
            }
        } catch (IOException ignored) {}
    }

    @Override
    public void close() throws IOException { server.close(); }
}
