package cfucli.warren.wormhole.probe;

import module java.base;

/**
 * A transit relay on localhost (the protocol of transit.magic-wormhole.io: "please relay TOKEN for side SIDE\n",
 * "ok\n" to both, then bytes both ways) that can cut every connection it carries, to simulate a network drop.
 */
final class LocalRelay implements Closeable {
    final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    final Map<String, Socket> waiting = new HashMap<>();
    final Set<Socket> open = ConcurrentHashMap.newKeySet();
    volatile int cuts;

    LocalRelay() throws IOException {
        Thread.ofPlatform().daemon().start(this::acceptLoop);
    }

    int port() { return server.getLocalPort(); }

    void acceptLoop() {
        while (!server.isClosed()) {
            try {
                var s = server.accept();
                open.add(s);
                Thread.ofPlatform().daemon().start(() -> pair(s));
            } catch (IOException e) {
                return;
            }
        }
    }

    void pair(Socket s) {
        try {
            var line = new StringBuilder();
            for (int c; (c = s.getInputStream().read()) != '\n'; ) {
                if (c < 0) throw new IOException("closed");
                line.append((char) c);
            }
            var parts = line.toString().split(" ");
            var token = parts[2];
            Socket other;
            synchronized (waiting) {
                other = waiting.remove(token);
                if (other == null) { waiting.put(token, s); return; }
            }
            for (var x : List.of(s, other)) { x.getOutputStream().write("ok\n".getBytes()); x.getOutputStream().flush(); }
            Thread.ofPlatform().daemon().start(() -> pump(s, other));
            Thread.ofPlatform().daemon().start(() -> pump(other, s));
        } catch (IOException e) {
            quietly(s);
        }
    }

    static void pump(Socket from, Socket to) {
        try {
            from.getInputStream().transferTo(to.getOutputStream());
        } catch (IOException ignored) {
        } finally {
            quietly(from);
            quietly(to);
        }
    }

    /** Cuts every connection now (new ones are still accepted). */
    void cut() {
        cuts++;
        for (var s : open) quietly(s);
        open.clear();
        synchronized (waiting) { waiting.clear(); }
    }

    static void quietly(Socket s) {
        try { s.close(); } catch (IOException ignored) {}
    }

    @Override
    public void close() throws IOException {
        cut();
        server.close();
    }
}
