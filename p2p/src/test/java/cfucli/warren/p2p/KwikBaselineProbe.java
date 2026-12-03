package cfucli.warren.p2p;

import module java.base;
import tech.kwik.core.QuicClientConnection;
import tech.kwik.core.log.*;
import tech.kwik.core.server.ServerConnector;

/** Throughput of plain Kwik on loopback (its own sockets), against which the shared-port setup is compared. */
public final class KwikBaselineProbe {
    public static void main(String[] args) throws Exception {
        System.setProperty("tech.kwik.core.no-security-warnings", "true");
        var mib = args.length > 0 ? Integer.parseInt(args[0]) : 64;
        var socket = new DatagramSocket(0);
        socket.setReceiveBufferSize(4 << 20);
        var server = ServerConnector.builder().withSocket(socket).withKeyStore(SelfSigned.keyStore(), SelfSigned.ALIAS, SelfSigned.PASSWORD)
            .withConfiguration(QuicServer.config()).withLogger(new NullLogger()).build();
        var received = new CompletableFuture<Long>();
        server.registerApplicationProtocol("b", (p, c) -> new StreamTaker(s -> Thread.ofPlatform().start(() -> {
            try {
                received.complete(s.getInputStream().transferTo(OutputStream.nullOutputStream()));
            } catch (IOException e) {
                received.completeExceptionally(e);
            }
        })));
        server.start();
        var c = QuicClientConnection.newBuilder().uri(URI.create("https://127.0.0.1:" + socket.getLocalPort())).applicationProtocol("b")
            .noServerCertificateCheck().connectTimeout(Duration.ofSeconds(5)).defaultStreamReceiveBufferSize(QuicServer.STREAM_BUFFER).build();
        c.connect();
        var s = c.createStream(true);
        var buf = new byte[1 << 16];
        var t0 = System.nanoTime();
        for (long i = 0; i < (long) mib << 4; i++) s.getOutputStream().write(buf);
        s.getOutputStream().close();
        var n = received.get(120, TimeUnit.SECONDS);
        var secs = (System.nanoTime() - t0) / 1e9;
        System.out.printf("plain kwik loopback: %d MiB in %.2f s = %.1f MiB/s%n", n >> 20, secs, (n >> 20) / secs);
        c.close();
        server.close();
        System.exit(0);
    }
}
