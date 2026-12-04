package cfucli.warren.wormhole.dilation;

import module java.base;

import static cfucli.warren.wormhole.json.Json.*;

/** Dilation versions we speak ("ged", as Python 0.25) and what our {@code version} message says about them. */
public final class Abilities {
    public static final List<String> VERSIONS = List.of("ged");
    /** Our dilation ability: a relay link is replaced by a better path found in the same generation. */
    public static final String UPGRADE = "warren-upgrade-v1";

    private Abilities() {}

    /** What goes into our {@code version} message so the peer knows we can dilate. */
    public static Map<String, Object> versionFields(boolean quic) { return versionFields(quic, false); }

    public static Map<String, Object> versionFields(boolean quic, boolean tcpPunch) {
        var abilities = new ArrayList<Object>(List.of(obj("type", "direct-tcp-v1"), obj("type", "relay-v1")));
        if (quic) abilities.add(obj("type", QuicHints.TYPE));
        if (tcpPunch) abilities.add(obj("type", GenerationTcpPunch.TYPE));
        abilities.add(obj("type", UPGRADE));
        return obj("can-dilate", VERSIONS, "dilation-abilities", abilities);
    }

    /** Whether the peer's {@code version} message lists this type in {@code dilation-abilities}. */
    public static boolean offered(Map<String, Object> peerVersions, String type) {
        return list(peerVersions, "dilation-abilities").stream().anyMatch(a -> a instanceof Map<?, ?> m && type.equals(m.get("type")));
    }

    public static boolean supported(Map<String, Object> peerVersions) {
        return list(peerVersions, "can-dilate").stream().anyMatch(VERSIONS::contains);
    }
}
