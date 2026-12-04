package cfucli.warren.p2p;

import module java.base;

/** This machine's addresses a peer might reach: every interface that is up, without loopback, link-local and container bridges (docker, br-, veth, virbr), IPv4 first. */
public final class LocalAddresses {
    static final Pattern CONTAINER = Pattern.compile("docker|br-|veth|virbr|cni|flannel|podman");

    private LocalAddresses() {}

    public static List<String> list() {
        var out = new ArrayList<String>();
        try {
            for (var nif : NetworkInterface.networkInterfaces().toList()) {
                if (!nif.isUp() || nif.isLoopback() || CONTAINER.matcher(nif.getName()).lookingAt()) continue;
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
