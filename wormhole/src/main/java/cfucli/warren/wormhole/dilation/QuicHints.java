package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.p2p.Candidate;

import static cfucli.warren.wormhole.json.Json.*;

/**
 * Our dilation hint type for QUIC candidates, {@code warren-quic-v1}. Sent only to a peer whose {@code version}
 * message lists it in {@code dilation-abilities}; other implementations ignore unknown hint types anyway.
 */
final class QuicHints {
    static final String TYPE = "warren-quic-v1", ALPN = "warren-dilation";

    private QuicHints() {}

    static List<Object> encode(List<Candidate> candidates) {
        return candidates.stream().map(c -> (Object) obj("type", TYPE, "role", c.role(), "kind", c.kind(),
            "hostname", c.host(), "port", c.port(), "priority", 0.0)).toList();
    }

    @SuppressWarnings("unchecked")
    static List<Candidate> parse(List<?> hints) {
        var out = new ArrayList<Candidate>();
        for (var h : hints) {
            if (!(h instanceof Map<?, ?> raw) || !TYPE.equals(raw.get("type"))) continue;
            var m = (Map<String, Object>) raw;
            var port = num(m, "port", -1);
            var host = str(m, "hostname");
            var role = str(m, "role");
            if (host == null || port <= 0 || port > 65535 || !(Candidate.SERVER.equals(role) || Candidate.CLIENT.equals(role))) continue;
            out.add(new Candidate().role(role).kind(str(m, "kind")).host(host).port((int) port));
        }
        return out;
    }

    /** Whether the peer's {@code version} message says it understands these hints. */
    static boolean offeredBy(Map<String, Object> peerVersions) {
        return list(peerVersions, "dilation-abilities").stream().anyMatch(a -> a instanceof Map<?, ?> m && TYPE.equals(m.get("type")));
    }
}
