package cfucli.wormhole.transit;

import module java.base;

import static cfucli.wormhole.json.Json.*;

/** The {@code transit} message: our abilities and hints out, the peer's direct and relay hints in. */
public final class Hints {
    public final Set<HostPort> direct = new LinkedHashSet<>(), relays = new LinkedHashSet<>();

    public static Map<String, Object> ours(int listenPort, HostPort relay) {
        return obj("abilities-v1", List.of(obj("type", "direct-tcp-v1"), obj("type", "relay-v1")), "hints-v1", hintList(listenPort, relay));
    }

    /** Our hints as a list: a direct hint per local address (when listening), then the relay. */
    public static List<Object> hintList(int listenPort, HostPort relay) {
        var hints = new ArrayList<Object>();
        if (listenPort > 0)
            for (var a : localAddresses()) hints.add(obj("type", "direct-tcp-v1", "priority", 0.0, "hostname", a, "port", listenPort));
        if (relay != null)
            hints.add(obj("type", "relay-v1", "hints",
                List.of(obj("type", "direct-tcp-v1", "priority", 2.0, "hostname", relay.host(), "port", relay.port()))));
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
                case "relay-v1" -> {
                    for (var r : list(hint, "hints"))
                        if (r instanceof Map<?, ?> rm && "direct-tcp-v1".equals(rm.get("type"))) add(relays, (Map<String, Object>) rm);
                }
                default -> {}
            }
        }
    }

    static void add(Set<HostPort> into, Map<String, Object> hint) {
        var host = str(hint, "hostname");
        var port = num(hint, "port", -1);
        if (host != null && port > 0 && port < 65536) into.add(new HostPort(host, (int) port));
    }

    static List<String> localAddresses() {
        var out = new ArrayList<String>();
        try {
            for (var nif : NetworkInterface.networkInterfaces().toList()) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (var a : nif.inetAddresses().toList()) {
                    if (a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()) continue;
                    var s = a.getHostAddress();
                    out.add(s.contains("%") ? s.substring(0, s.indexOf('%')) : s);
                }
            }
        } catch (SocketException ignored) {}
        out.sort(Comparator.comparing(s -> s.contains(":")));
        return out;
    }
}
