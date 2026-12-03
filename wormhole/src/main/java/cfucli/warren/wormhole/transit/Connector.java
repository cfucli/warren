package cfucli.warren.wormhole.transit;

import module java.base;
import cfucli.warren.wormhole.WormholeException;
import cfucli.warren.wormhole.crypto.SecretBox;
import cfucli.warren.p2p.HostPort;

/** Races direct connections (both directions) and relay connections; the sender picks the first that completes the handshake. */
public final class Connector implements Closeable {
    final TransitKeys keys;
    final boolean sender;
    final ServerSocket listener;
    final CompletableFuture<RecordPipe> winner = new CompletableFuture<>();
    final Set<Closeable> open = ConcurrentHashMap.newKeySet();
    final String relaySide = HexFormat.of().formatHex(SecretBox.random(8));
    volatile boolean closed;

    /** Opens the listening socket now, so its port can go into our hints before the race starts. */
    public Connector(byte[] transitKey, boolean sender, boolean listen) throws IOException {
        this.keys = new TransitKeys(transitKey);
        this.sender = sender;
        this.listener = listen ? new ServerSocket(0, 50) : null;
        if (listener != null) open.add(listener);
    }

    public int port() { return listener == null ? 0 : listener.getLocalPort(); }

    public RecordPipe connect(Hints theirs, Collection<HostPort> relays, Duration relayDelay, Duration timeout)
            throws WormholeException, InterruptedException {
        if (listener != null) Thread.ofVirtual().start(this::acceptLoop);
        for (var hp : theirs.direct) Thread.ofVirtual().start(() -> dial(hp, false));
        var delay = theirs.direct.isEmpty() && listener == null ? Duration.ZERO : relayDelay;
        for (var hp : relays)
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(delay);
                    if (!winner.isDone()) dial(hp, true);
                } catch (InterruptedException ignored) {}
            });
        try {
            return winner.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new WormholeException("could not connect to the peer within " + timeout.toSeconds()
                + " s (direct hints " + theirs.direct + ", relays " + relays + ")");
        } catch (ExecutionException e) {
            throw new WormholeException("transit failed: " + e.getCause().getMessage());
        } finally {
            closeLosers();
        }
    }

    void acceptLoop() {
        while (!closed && !winner.isDone()) {
            try {
                var s = listener.accept();
                Thread.ofVirtual().start(() -> handshake(s, "direct from " + s.getRemoteSocketAddress()));
            } catch (IOException e) {
                return;
            }
        }
    }

    void dial(HostPort hp, boolean relay) {
        var s = new Socket();
        open.add(s);
        try {
            s.connect(new InetSocketAddress(hp.host(), hp.port()), 10_000);
            if (relay) {
                s.setSoTimeout(120_000);
                s.getOutputStream().write(keys.relayHandshake(relaySide));
                s.getOutputStream().flush();
                var line = readLine(s.getInputStream());
                if (!"ok".equals(line)) throw new IOException("relay said: " + line);
            }
            handshake(s, (relay ? "relay " : "direct to ") + hp);
        } catch (IOException e) {
            quietly(s);
        }
    }

    void handshake(Socket s, String description) {
        open.add(s);
        try {
            s.setSoTimeout(30_000);
            s.setTcpNoDelay(true);
            var in = s.getInputStream();
            var out = s.getOutputStream();
            out.write(sender ? keys.senderHandshake() : keys.receiverHandshake());
            out.flush();
            var expected = sender ? keys.receiverHandshake() : keys.senderHandshake();
            if (!MessageDigest.isEqual(expected, in.readNBytes(expected.length))) throw new IOException("bad handshake");
            if (sender) {
                synchronized (winner) {
                    if (winner.isDone() || closed) { out.write("nevermind\n".getBytes()); throw new IOException("lost the race"); }
                    out.write("go\n".getBytes());
                    out.flush();
                    win(s, in, description);
                }
            } else {
                if (!Arrays.equals("go\n".getBytes(), in.readNBytes(3))) throw new IOException("sender did not say go");
                synchronized (winner) {
                    if (winner.isDone() || closed) throw new IOException("lost the race");
                    win(s, in, description);
                }
            }
        } catch (IOException e) {
            quietly(s);
        }
    }

    void win(Socket s, InputStream in, String description) throws IOException {
        s.setSoTimeout(120_000);
        open.remove(s);
        var pipe = new RecordPipe(s, in, keys, sender, description);
        if (!winner.complete(pipe)) pipe.close();
    }

    static String readLine(InputStream in) throws IOException {
        var sb = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0 || sb.length() > 1024) throw new IOException("relay closed the connection");
            sb.append((char) c);
        }
        return sb.toString();
    }

    void closeLosers() {
        closed = true;
        for (var c : open) quietly(c);
        open.clear();
    }

    static void quietly(Closeable c) {
        try { c.close(); } catch (IOException ignored) {}
    }

    @Override
    public void close() {
        closeLosers();
        winner.cancel(false);
    }
}
