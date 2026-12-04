package cfucli.warren.wormhole.transit;

import java.net.URI;
import cfucli.warren.p2p.HostPort;

/** Names a transit relay for reports: the volunteers' public relay, or the host of any other. */
public final class Relays {
    private Relays() {}

    public static String label(HostPort hp) { return hp.host().endsWith("magic-wormhole.io") ? "public" : hp.host(); }

    public static String label(URI url) { return url.getHost() == null ? "websocket" : url.getHost(); }

    /** The relay token in the URL too, so a relay can route both ends to one place before reading a byte. */
    public static URI withToken(URI url, String token) {
        var s = url.toString();
        return URI.create(s + (url.getRawQuery() == null ? "?" : "&") + "t=" + token);
    }
}
