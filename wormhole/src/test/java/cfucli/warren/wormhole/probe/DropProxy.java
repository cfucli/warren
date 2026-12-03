package cfucli.warren.wormhole.probe;

import module java.base;

/** A TCP forwarder on localhost that can cut every connection and refuse new ones for a while. */
final class DropProxy implements Closeable {
    final String host;
    final int targetPort;
    final Set<Socket> open = ConcurrentHashMap.newKeySet();
    volatile ServerSocket server;
    volatile boolean closed;
    final int port;

    DropProxy(String host, int targetPort) throws IOException {
        this.host = host;
        this.targetPort = targetPort;
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        port = server.getLocalPort();
        Thread.ofVirtual().start(() -> acceptLoop(server));
    }

    void acceptLoop(ServerSocket ss) {
        while (!closed && !ss.isClosed()) {
            try {
                var client = ss.accept();
                var upstream = new Socket(host, targetPort);
                open.add(client);
                open.add(upstream);
                Thread.ofVirtual().start(() -> pump(client, upstream));
                Thread.ofVirtual().start(() -> pump(upstream, client));
            } catch (IOException e) {
                return;
            }
        }
    }

    static void pump(Socket from, Socket to) {
        try {
            from.getInputStream().transferTo(to.getOutputStream());
        } catch (IOException ignored) {
        } finally {
            try { from.close(); to.close(); } catch (IOException ignored) {}
        }
    }

    /** Cuts every open connection, refuses new ones for {@code downMillis}, then listens again on the same port. */
    void cut(long downMillis) throws Exception {
        server.close();
        for (var s : open) s.close();
        open.clear();
        Thread.sleep(downMillis);
        server = new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(() -> acceptLoop(server));
    }

    @Override
    public void close() throws IOException {
        closed = true;
        server.close();
        for (var s : open) s.close();
    }
}
