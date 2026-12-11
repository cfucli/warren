package cfucli.warren.p2p;

import module java.base;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Throughput of a QUIC pipe against plain TCP over the same simulated link (delay, cap, loss). */
class ImpairedLinkTest {
    static final String ALPN = "warren-test";

    static int mib() { return Integer.getInteger("link.mib", 20); }
    static int delay() { return Integer.getInteger("link.delayMs", 40); }
    static long cap() { return Long.getLong("link.capBytes", 0L); }
    static double loss() { return Double.parseDouble(System.getProperty("link.loss", "0")); }

    /** MiB/s moving {@code mib} MiB from the client to the server over QUIC through the link. */
    static double quic(Link link, int mib) throws Exception {
        var ends = link.pair();
        try (var clientPort = new UdpPort(ends[0]); var serverPort = new UdpPort(ends[1])) {
            var accepted = new CompletableFuture<Pipe>();
            var server = new QuicServer(serverPort, ALPN, r -> Via.direct(Transport.QUIC, r, true), accepted::complete);
            var target = ends[1].local;
            try (var client = QuicDial.connect(clientPort, target, ALPN, Via.direct(Transport.QUIC, target, false), Duration.ofSeconds(20))) {
                var size = mib << 20;
                var data = new byte[1 << 16];
                new Random(7).nextBytes(data);
                var writer = Thread.ofPlatform().start(() -> {
                    try {
                        for (int sent = 0; sent < size; sent += data.length) client.out().write(data);
                        client.out().flush();
                    } catch (IOException e) { throw new UncheckedIOException(e); }
                });
                var pipe = accepted.get(20, TimeUnit.SECONDS);
                var t0 = System.nanoTime();
                var got = pipe.in().readNBytes(size);
                var secs = (System.nanoTime() - t0) / 1e9;
                writer.join();
                assertEquals(size, got.length);
                pipe.close();
                return mib / secs;
            } finally { server.close(); }
        }
    }

    static double tcp(Link link, int mib) throws Exception {
        try (var ss = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
             var proxy = link.new Tcp(new InetSocketAddress(InetAddress.getLoopbackAddress(), ss.getLocalPort()))) {
            var size = mib << 20;
            var writer = Thread.ofPlatform().start(() -> {
                try (var c = new Socket(InetAddress.getLoopbackAddress(), proxy.port())) {
                    var data = new byte[1 << 16];
                    for (int sent = 0; sent < size; sent += data.length) c.getOutputStream().write(data);
                    c.getOutputStream().flush();
                    c.getInputStream().read();
                } catch (IOException e) { throw new UncheckedIOException(e); }
            });
            try (var s = ss.accept()) {
                var t0 = System.nanoTime();
                var got = s.getInputStream().readNBytes(size);
                var secs = (System.nanoTime() - t0) / 1e9;
                assertEquals(size, got.length);
                s.getOutputStream().write(1);
                writer.join();
                return mib / secs;
            }
        }
    }

    public static void main(String[] a) throws Exception {
        var link = new Link(delay(), cap(), loss());
        System.out.printf("%s %.2f MiB/s%n", a[0], a[0].equals("tcp") ? tcp(link, mib()) : quic(link, mib()));
        System.exit(0);
    }

    /** Prints and checks QUIC against TCP on one link. TCP is the ceiling: its proxy never drops, QUIC's link does. */
    static void compare(String name, Link link, int mib, double minRatio) throws Exception {
        var t = tcp(link, mib);
        var q = quic(link, mib);
        System.out.printf("LINK %s, %d MiB: TCP %.2f MiB/s, QUIC %.2f MiB/s (%.0f%% of TCP)%n", name, mib, t, q, 100 * q / t);
        assertTrue(q >= minRatio * t, name + ": QUIC " + q + " MiB/s is below " + minRatio + " of TCP " + t + " MiB/s");
    }

    /** The real failure: a long path with a little random loss. Kwik's NewReno gave about 1% of TCP here (0.13 MiB/s); 10% is the bar. */
    @Test
    void lossyLongLinkStaysFast() throws Exception {
        compare("80 ms RTT, 1% loss each way", new Link(40, 0, 0.01), 6, 0.10);
    }

    /** A bandwidth-limited link (16 Mbit/s, 100 ms queue): the pipe must fill most of it. */
    @Test
    void cappedLinkIsFilled() throws Exception {
        var link = new Link(40, 2_000_000, 0);
        var q = quic(link, 6);
        System.out.printf("LINK 80 ms RTT, 2 MB/s cap, 6 MiB: QUIC %.2f MiB/s (cap 1.91)%n", q);
        assertTrue(q >= 0.6 * 1.91, "QUIC " + q + " MiB/s fills less than 60% of the cap");
    }
}
