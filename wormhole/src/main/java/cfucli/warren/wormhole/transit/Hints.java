package cfucli.warren.wormhole.transit;

import module java.base;
import cfucli.warren.p2p.*;

import static cfucli.warren.wormhole.json.Json.*;

/** The {@code transit} message: our abilities and hints out, the peer's direct and relay hints in. */
public final class Hints {
    public final Set<HostPort> direct = new LinkedHashSet<>(), relays = new LinkedHashSet<>();
    public final Set<URI> wsRelays = new LinkedHashSet<>();

    public static Map<String, Object> ours(int listenPort, HostPort relay) {
        return obj("abilities-v1", List.of(obj("type", "direct-tcp-v1"), obj("type", "relay-v1")), "hints-v1", hintList(listenPort, relay));
    }

    /** Our hints as a list: a direct hint per local address (when listening), then the relay. */
    public static List<Object> hintList(int listenPort, HostPort relay) {
        var hints = new ArrayList<Object>();
        if (listenPort > 0)
            for (var a : LocalAddresses.list()) hints.add(obj("type", "direct-tcp-v1", "priority", 0.0, "hostname", a, "port", listenPort));
        if (relay != null)
            hints.add(obj("type", "relay-v1", "hints",
                List.of(obj("type", "direct-tcp-v1", "priority", 2.0, "hostname", relay.host(), "port", relay.port()))));
        return hints;
    }

    /** The same, plus a relay-v2 hint (as magic-wormhole.rs writes it) per WebSocket relay. */
    public static List<Object> hintList(int listenPort, HostPort relay, List<URI> wsRelays) {
        var hints = new ArrayList<Object>(hintList(listenPort, relay));
        for (var u : wsRelays) hints.add(obj("type", "relay-v2", "hints", List.of(obj("type", "websocket", "url", u.toString()))));
        return hints;
    }

    public void addTheirs(Map<String, Object> transit) { addHintList(list(transit, "hints-v1")); }

    @SuppressWarnings("unchecked")
    public void addHintList(List<?> hintList) {
        for (var h : hintList) {
            if (!(h instanceof Map<?, ?> raw)) continue;
            var hint = (Map<String, Object>) raw;
            switch (String.valueOf(hint.get("type"))) {
                case "direct-tcp-v1" -> add(direct, hint);
                case "relay-v1", "relay-v2" -> {
                    for (var r : list(hint, "hints")) {
                        if (r instanceof Map<?, ?> rm && "direct-tcp-v1".equals(rm.get("type"))) add(relays, (Map<String, Object>) rm);
                        if (r instanceof Map<?, ?> rm && "websocket".equals(rm.get("type")) && rm.get("url") instanceof String u) addWs(u);
                    }
                }
                default -> {}
            }
        }
    }

    void addWs(String url) {
        try {
            var u = URI.create(url);
            if ("ws".equals(u.getScheme()) || "wss".equals(u.getScheme())) wsRelays.add(u);
        } catch (IllegalArgumentException ignored) {}
    }

    static void add(Set<HostPort> into, Map<String, Object> hint) {
        var host = str(hint, "hostname");
        var port = num(hint, "port", -1);
        if (host != null && port > 0 && port < 65536) into.add(new HostPort(host, (int) port));
    }
}
