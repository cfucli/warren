package cfucli.warren.p2p;

import module java.base;

/**
 * What the router in front of this machine supports. {@code MapProbe discover}: the likely gateways, a PCP/NAT-PMP
 * answer from each, the UPnP gateway and its external address; changes nothing. {@code MapProbe map <tcp|udp>}: opens a
 * listener, maps it for 120 s, reports the mapping, and removes it again.
 */
public final class MapProbe {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("map")) map(!args[1].equals("udp"));
        else discover();
        System.exit(0);
    }

    static void discover() throws Exception {
        for (var gw : Gateways.likely()) {
            try (var s = new DatagramSocket()) {
                s.connect(gw, Pcp.PORT);
                var answer = Pcp.ask(s, new byte[]{0, 0});
                System.out.println("gateway " + gw.getHostAddress() + ": NAT-PMP external-address request -> "
                    + (answer == null ? "no answer" : HexFormat.of().formatHex(answer)));
            }
        }
        var u = Upnp.discover(PortMapper.DISCOVER);
        if (u == null) System.out.println("UPnP: no gateway answered the SSDP search");
        else System.out.println("UPnP: " + u.serviceType + " at " + u.control + ", external address " + u.externalIp());
    }

    static void map(boolean tcp) throws Exception {
        try (var listener = new ServerSocket(0); var mapper = new PortMapper()) {
            var t0 = System.nanoTime();
            var m = mapper.map(tcp, listener.getLocalPort(), 120);
            System.out.println("mapping " + (m == null ? "failed" : m.describe()) + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        }
        System.out.println("removed again");
    }
}
