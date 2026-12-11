package cfucli.warren.p2p;

import module java.base;
import tech.kwik.core.log.NullLogger;
import tech.kwik.core.server.*;

/**
 * The QUIC server side of a {@link UdpPort}: a Kwik server per client address, so every connection knows where it
 * came from. The first stream the client opens becomes a {@link Pipe}, handed to {@code accepted}. Closing this
 * stops servers that have not produced a pipe; a pipe keeps its server (and the port) until the pipe is closed.
 */
public final class QuicServer implements Closeable {
    static final long STREAM_BUFFER = 8L << 20;
    static volatile KeyStore keys;

    final UdpPort port;
    final String alpn;
    final Function<InetSocketAddress, Via> via;
    final Consumer<Pipe> accepted;
    final Set<ServerConnector> pending = ConcurrentHashMap.newKeySet();
    volatile boolean closed;

    public QuicServer(UdpPort port, String alpn, Function<InetSocketAddress, Via> via, Consumer<Pipe> accepted) {
        this.port = port;
        this.alpn = alpn;
        this.via = via;
        this.accepted = accepted;
        port.onNewRemote(this::arrived);
    }

    /** A QUIC version 1 Initial packet: long header, version 1, packet type 0, padded to 1200 bytes. */
    static boolean initial(byte[] p) {
        return p.length >= 1200 && (p[0] & 0xf0) == 0xc0 && p[1] == 0 && p[2] == 0 && p[3] == 0 && p[4] == 1;
    }

    synchronized void arrived(UdpPort p, InetSocketAddress remote, byte[] first) {
        if (closed || !initial(first)) return;
        try {
            var view = p.view(remote);
            var server = ServerConnector.builder().withSocket(view).withKeyStore(keyStore(), SelfSigned.ALIAS, SelfSigned.PASSWORD)
                .withConfiguration(config()).withLogger(new NullLogger()).build();
            pending.add(server);
            server.registerApplicationProtocol(alpn, (protocol, c) -> {
                if (Cc.enabled()) Cc.install(c);
                return new StreamTaker(s -> {
                if (!pending.remove(server)) { c.close(); return; }
                port.retain();
                accepted.accept(new Pipe(s.getInputStream(), s.getOutputStream(), () -> {
                    if (QuicDial.DEBUG) System.err.println("quic server " + remote + ": " + c.getStats());
                    c.close();
                    server.close();
                    port.release();
                }, via.apply(remote)));
                });
            });
            server.start();
            view.deliver(first, 0, first.length, remote);
        } catch (Exception e) {
            // no server for this remote; its client will time out
        }
    }

    static ServerConnectionConfig config() {
        return ServerConnectionConfig.builder().maxIdleTimeoutInSeconds(60).maxConnectionBufferSize(2 * STREAM_BUFFER)
            .maxBidirectionalStreamBufferSize(STREAM_BUFFER).maxUnidirectionalStreamBufferSize(1 << 16)
            .maxOpenPeerInitiatedBidirectionalStreams(4).maxOpenPeerInitiatedUnidirectionalStreams(0)
            .retryRequired(false).connectionIdLength(8).build();
    }

    static KeyStore keyStore() throws GeneralSecurityException, IOException {
        if (keys == null) synchronized (QuicServer.class) { if (keys == null) keys = SelfSigned.keyStore(); }
        return keys;
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (var s : pending) s.close();
        pending.clear();
    }
}
