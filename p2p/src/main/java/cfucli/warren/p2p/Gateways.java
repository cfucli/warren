package cfucli.warren.p2p;

import module java.base;

/**
 * Where the router probably is. Java cannot read the routing table, so: the first address of every private IPv4
 * network this machine is on (192.168.1.66/24 gives 192.168.1.1), as home routers almost always sit there.
 */
final class Gateways {
    private Gateways() {}

    static List<InetAddress> likely() {
        var out = new ArrayList<InetAddress>();
        try {
            for (var nif : NetworkInterface.networkInterfaces().toList()) {
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) continue;
                for (var ia : nif.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof Inet4Address a) || !a.isSiteLocalAddress()) continue;
                    var prefix = ia.getNetworkPrefixLength();
                    if (prefix < 8 || prefix > 30) continue;
                    var ip = ByteBuffer.wrap(a.getAddress()).getInt();
                    var net = ip & (int) (0xffffffffL << (32 - prefix));
                    var first = InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(net + 1).array());
                    if (!out.contains(first) && !first.equals(a)) out.add(first);
                }
            }
        } catch (IOException ignored) {}
        return out;
    }

    /** Our address on the network the gateway is on (what the gateway sees us as). */
    static InetAddress localAddressTowards(InetAddress gateway) throws SocketException {
        try (var s = new DatagramSocket()) {
            s.connect(gateway, 9);
            return s.getLocalAddress();
        }
    }
}
