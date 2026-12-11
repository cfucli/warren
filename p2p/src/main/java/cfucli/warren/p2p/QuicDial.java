package cfucli.warren.p2p;

import module java.base;
import tech.kwik.core.QuicClientConnection;

/**
 * The QUIC client side: a connection from a {@link UdpPort} to one server address, and its first stream as a
 * {@link Pipe}. The server's certificate is not checked: the protocol inside the stream authenticates the peer.
 */
public final class QuicDial {
    static {
        if (System.getProperty("tech.kwik.core.no-security-warnings") == null) System.setProperty("tech.kwik.core.no-security-warnings", "true");
    }

    static final boolean DEBUG = Boolean.getBoolean("cfucli.warren.quic.stats");

    private QuicDial() {}

    public static Pipe connect(UdpPort port, InetSocketAddress server, String alpn, Via via, Duration timeout) throws IOException {
        var view = port.view(server);
        var c = QuicClientConnection.newBuilder()
            .uri(URI.create("https://" + new HostPort(Via.compact(server.getAddress()), server.getPort())))
            .applicationProtocol(alpn)
            .socketFactory(destination -> view)
            .noServerCertificateCheck()
            .connectTimeout(timeout)
            .maxIdleTimeout(Duration.ofSeconds(60))
            .defaultStreamReceiveBufferSize(QuicServer.STREAM_BUFFER)
            .build();
        if (Cc.enabled()) Cc.install(c);
        try {
            c.connect();
            c.keepAlive(15);
            var s = c.createStream(true);
            port.retain();
            return new Pipe(s.getInputStream(), s.getOutputStream(), () -> {
                if (DEBUG) System.err.println("quic client " + server + ": " + c.getStats());
                c.close();
                view.close();
                port.release();
            }, via);
        } catch (IOException | RuntimeException e) {
            c.close();
            view.close();
            throw e;
        }
    }
}
