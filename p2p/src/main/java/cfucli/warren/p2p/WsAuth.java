package cfucli.warren.p2p;

import module java.base;

/**
 * Who we are to a WebSocket relay that asks (cfucli's own Worker relay serves signed-in people only and meters each
 * one). The application sets one provider for the whole process: given the relay's URL it answers the bearer token
 * to send, or empty for a relay that needs none. Without a provider nothing is sent, as for any public relay.
 */
public final class WsAuth {
    static volatile Function<URI, Optional<String>> bearer = u -> Optional.empty();

    private WsAuth() {}

    public static void bearer(Function<URI, Optional<String>> provider) { bearer = provider; }

    static Optional<String> bearerFor(URI url) { return bearer.apply(url); }
}
