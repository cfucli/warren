package cfucli.warren.p2p;

import module java.base;
import datapotter.datahelper.Data;

/** How one connection was made: the transport, the route, the address at the other end of our socket, and the relay if any. */
@Data
public final class Via extends Via_A {
    Transport transport;
    Route route;
    String remote;
    Boolean ipv6;
    Boolean inbound;
    String relay;
    String method;

    /** A direct connection, LAN when the other end has a private, unique-local or loopback address. */
    public static Via direct(Transport transport, InetSocketAddress remote, boolean inbound) {
        var a = remote.getAddress();
        var lan = a != null && (a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isLoopbackAddress() || uniqueLocal(a));
        return new Via().transport(transport).route(lan ? Route.LAN : Route.DIRECT).remote(text(remote))
            .ipv6(a instanceof Inet6Address).inbound(inbound);
    }

    /** For a dial: an IP literal is classified, a host name is never looked up here (it counts as direct). */
    public static Via direct(Transport transport, HostPort hp) {
        InetSocketAddress a;
        try {
            a = new InetSocketAddress(InetAddress.ofLiteral(hp.host()), hp.port());
        } catch (IllegalArgumentException e) {
            a = InetSocketAddress.createUnresolved(hp.host(), hp.port());
        }
        return direct(transport, a, false);
    }

    /** A relay reached by URL (a WebSocket relay): the remote is the URL. */
    public static Via relay(Transport transport, URI url, String label) {
        return new Via().transport(transport).route(Route.RELAY).remote(url.toString()).ipv6(false).inbound(false).relay(label);
    }

    public static Via relay(Transport transport, HostPort relay, String label) {
        return new Via().transport(transport).route(Route.RELAY).remote(relay.toString())
            .ipv6(relay.host().contains(":")).inbound(false).relay(label);
    }

    static boolean uniqueLocal(InetAddress a) { return a instanceof Inet6Address && (a.getAddress()[0] & 0xfe) == 0xfc; }

    static String text(InetSocketAddress a) {
        return new HostPort(a.getAddress() == null ? a.getHostString() : compact(a.getAddress()), a.getPort()).toString();
    }

    /** IPv6 in the short form of RFC 5952 (the longest run of zero groups as {@code ::}), without a scope. */
    public static String compact(InetAddress address) {
        var text = address.getHostAddress().replaceAll("%.*$", "");
        if (!(address instanceof Inet6Address)) return text;
        var g = text.split(":");
        int best = -1, bestLen = 1;
        for (int i = 0; i < g.length; ) {
            if (!g[i].equals("0")) { i++; continue; }
            var j = i;
            while (j < g.length && g[j].equals("0")) j++;
            if (j - i > bestLen) { best = i; bestLen = j - i; }
            i = j;
        }
        if (best < 0) return text;
        return String.join(":", Arrays.copyOfRange(g, 0, best)) + "::" + String.join(":", Arrays.copyOfRange(g, best + bestLen, g.length));
    }

    /** For people and logs: {@code tcp direct ipv6, dialled [2001:db8::1]:4001}, {@code tcp relay (public) transit.magic-wormhole.io:4001}. */
    public String describe() {
        var kind = transport.name().toLowerCase() + " " + route.name().toLowerCase();
        if (route == Route.RELAY) return kind + (relay == null ? "" : " (" + relay + ")") + " " + remote;
        return kind + (method == null ? "" : " (" + method + ")") + (Boolean.TRUE.equals(ipv6) ? " ipv6" : " ipv4")
            + (Boolean.TRUE.equals(inbound) ? ", accepted from " : ", dialled ") + remote;
    }
}
