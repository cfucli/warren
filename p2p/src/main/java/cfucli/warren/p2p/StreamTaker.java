package cfucli.warren.p2p;

import module java.base;
import tech.kwik.core.QuicStream;
import tech.kwik.core.server.ApplicationProtocolConnection;

/** Hands the first bidirectional stream the peer opens on a QUIC connection to {@code taker}; later ones are refused. */
final class StreamTaker implements ApplicationProtocolConnection {
    final Consumer<QuicStream> taker;
    final AtomicBoolean taken = new AtomicBoolean();

    StreamTaker(Consumer<QuicStream> taker) { this.taker = taker; }

    @Override
    public void acceptPeerInitiatedStream(QuicStream stream) {
        if (stream.isBidirectional() && taken.compareAndSet(false, true)) taker.accept(stream);
        else stream.resetStream(1);
    }
}
