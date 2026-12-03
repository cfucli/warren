package cfucli.warren.p2p;

import module java.base;

/** This machine's addresses a peer might reach: every interface that is up, without loopback and link-local, IPv4 first. */
public final class LocalAddresses {
    private LocalAddresses() {}

    public static List<String> list() {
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
