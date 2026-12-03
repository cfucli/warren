package cfucli.warren.p2p;

import module java.base;

/**
 * One side of a TCP hole-punching experiment. {@code TcpPunchProbe <stun host:port> <peer file> <seconds>}: learns this
 * side's TCP mapping from a STUN server that answers over TCP (keeping that connection open, so the mapping stays),
 * prints it, waits for the peer's mapping to appear in the file, then for {@code seconds} keeps connecting to it from
 * the same local port (simultaneous open) while also listening on that port.
 */
public final class TcpPunchProbe {
    public static void main(String[] args) throws Exception {
        var stun = HostPort.parse(args[0]);
        var peerFile = Path.of(args[1]);
        var seconds = Integer.parseInt(args[2]);
        var keep = new Socket();
        reuse(keep);
        keep.bind(new InetSocketAddress(0));
        keep.connect(new InetSocketAddress(stun.host(), stun.port()), 5000);
        var local = keep.getLocalPort();
        keep.setSoTimeout(5000);
        var txid = Stun.newTransactionId();
        keep.getOutputStream().write(Stun.request(txid));
        var in = new DataInputStream(keep.getInputStream());
        var head = in.readNBytes(20);
        var msg = ByteBuffer.allocate(20 + ((head[2] & 0xff) << 8 | head[3] & 0xff)).put(head);
        msg.put(in.readNBytes(msg.remaining()));
        System.out.println("MAPPED " + Stun.parse(msg.array(), 0, msg.capacity(), txid) + " LOCAL " + local);
        System.out.flush();
        String peer = null;
        for (int i = 0; i < 180 && peer == null; i++) {
            if (Files.exists(peerFile)) peer = Files.readString(peerFile).strip();
            if (peer == null || peer.isEmpty()) { peer = null; Thread.sleep(500); }
        }
        if (peer == null) { System.out.println("NO PEER"); System.exit(1); }
        var target = HostPort.parse(peer);
        var done = new CompletableFuture<String>();
        Thread.ofVirtual().start(() -> listen(local, done));
        var deadline = System.nanoTime() + seconds * 1_000_000_000L;
        var attempts = 0;
        var lastError = "";
        while (!done.isDone() && System.nanoTime() < deadline) {
            attempts++;
            try (var s = new Socket()) {
                reuse(s);
                s.bind(new InetSocketAddress(local));
                s.connect(new InetSocketAddress(target.host(), target.port()), 1500);
                done.complete(talk(s, "connected out on attempt " + attempts));
            } catch (IOException e) {
                lastError = e.getMessage();
                Thread.sleep(150);
            }
        }
        System.out.println(done.isDone() ? "PUNCHED " + done.join() : "FAILED after " + attempts + " attempts, last: " + lastError);
        System.exit(0);
    }

    /** SO_REUSEADDR, and SO_REUSEPORT where there is one (Linux); Windows also needs -Dsun.net.useExclusiveBind=false. */
    static void reuse(Socket s) throws IOException {
        s.setReuseAddress(true);
        if (s.supportedOptions().contains(StandardSocketOptions.SO_REUSEPORT)) s.setOption(StandardSocketOptions.SO_REUSEPORT, true);
    }

    static void listen(int port, CompletableFuture<String> done) {
        try (var server = new ServerSocket()) {
            server.setReuseAddress(true);
            if (server.supportedOptions().contains(StandardSocketOptions.SO_REUSEPORT)) server.setOption(StandardSocketOptions.SO_REUSEPORT, true);
            server.bind(new InetSocketAddress(port));
            server.setSoTimeout(1000);
            while (!done.isDone()) {
                try (var s = server.accept()) {
                    done.complete(talk(s, "accepted"));
                } catch (SocketTimeoutException ignored) {}
            }
        } catch (IOException e) {
            System.out.println("listen on " + port + ": " + e.getMessage());
        }
    }

    static String talk(Socket s, String how) throws IOException {
        s.setSoTimeout(5000);
        s.getOutputStream().write("hello\n".getBytes());
        var got = new String(s.getInputStream().readNBytes(6));
        return how + " " + s.getLocalSocketAddress() + " <-> " + s.getRemoteSocketAddress() + ", peer said " + got.strip();
    }
}
