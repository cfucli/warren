package cfucli.warren.wormhole.dilation;

import module java.base;

import static cfucli.warren.wormhole.json.Json.*;

/** Dilation versions we speak ("ged", as Python 0.25) and what our {@code version} message says about them. */
public final class Abilities {
    public static final List<String> VERSIONS = List.of("ged");

    private Abilities() {}

    /** What goes into our {@code version} message so the peer knows we can dilate. */
    public static Map<String, Object> versionFields() {
        return obj("can-dilate", VERSIONS, "dilation-abilities", List.of(obj("type", "direct-tcp-v1"), obj("type", "relay-v1")));
    }

    public static boolean supported(Map<String, Object> peerVersions) {
        return list(peerVersions, "can-dilate").stream().anyMatch(VERSIONS::contains);
    }
}
