package cfucli.warren.p2p;

import module java.base;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QuicLoopbackTest {
    static final String ALPN = "warren-test";

    @Test
    void certificateIsUsable() throws Exception {
        var ks = SelfSigned.keyStore();
        var cert = (java.security.cert.X509Certificate) ks.getCertificate(SelfSigned.ALIAS);
        cert.checkValidity();
        cert.verify(cert.getPublicKey());
        assertEquals("EC", cert.getPublicKey().getAlgorithm());
    }

    @Test
    void streamCarriesBytesBothWays() throws Exception {
        try (var serverPort = UdpPort.open(); var clientPort = UdpPort.open()) {
            var accepted = new CompletableFuture<Pipe>();
            var server = new QuicServer(serverPort, ALPN, r -> Via.direct(Transport.QUIC, r, true), accepted::complete);
            var target = new InetSocketAddress(InetAddress.getLoopbackAddress(), serverPort.port());
            var t0 = System.nanoTime();
            try (var client = QuicDial.connect(clientPort, target, ALPN, Via.direct(Transport.QUIC, target, false), Duration.ofSeconds(5))) {
                var size = 64 << 20;
                var data = new byte[size];
                new Random(7).nextBytes(data);
                var writer = Thread.ofPlatform().start(() -> {
                    try {
                        client.out().write(data);
                        client.out().flush();
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
                var pipe = accepted.get(5, TimeUnit.SECONDS);
                var got = pipe.in().readNBytes(size);
                writer.join();
                assertArrayEquals(data, got);
                pipe.out().write("pong".getBytes());
                pipe.out().flush();
                assertEquals("pong", new String(client.in().readNBytes(4)));
                var secs = (System.nanoTime() - t0) / 1e9;
                System.out.printf("QUIC loopback: 64 MiB in %.2f s (%.1f MiB/s), server saw %s%n", secs, 64 / secs, pipe.via().describe());
                pipe.close();
            }
            server.close();
        }
    }
}
