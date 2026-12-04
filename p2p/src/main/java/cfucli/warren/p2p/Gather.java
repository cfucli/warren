package cfucli.warren.p2p;

import module java.base;

/** Our candidates for one UDP port: the machine's own addresses, and what STUN servers see from outside. */
final class Gather {
    private Gather() {}

    static List<InetSocketAddress> host(UdpPort port) {
        var bound = port.local.getAddress();
        if (bound != null && !bound.isAnyLocalAddress()) return List.of(port.local);
        return LocalAddresses.list().stream().map(a -> new InetSocketAddress(InetAddress.ofLiteral(a), port.port())).toList();
    }

    /** The STUN answers, in the order of {@code servers} (null where a server did not answer). */
    static List<InetSocketAddress> stun(UdpPort port, List<InetSocketAddress> servers, Duration timeout) {
        var answers = new ArrayList<Future<InetSocketAddress>>();
        try (var ex = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var s : servers) answers.add(ex.submit(() -> {
                try {
                    return port.stun(s, timeout);
                } catch (Exception e) {
                    return null;
                }
            }));
        }
        return answers.stream().map(Future::resultNow).toList();
    }

    /** Distinct STUN answers that are not one of our own addresses: the server reflexive candidates. */
    static List<InetSocketAddress> reflexive(List<InetSocketAddress> answers, List<InetSocketAddress> host) {
        return answers.stream().filter(Objects::nonNull).map(UdpPort::normal).distinct().filter(a -> !host.contains(a)).toList();
    }

    /** What the answers say about the NAT in front of this port (IPv4 answers from different servers compared). */
    static String mapping(List<InetSocketAddress> answers, List<InetSocketAddress> host) {
        var v4 = answers.stream().filter(Objects::nonNull).map(UdpPort::normal).filter(a -> a.getAddress() instanceof Inet4Address).toList();
        if (v4.isEmpty()) return "no STUN answer over IPv4";
        if (v4.stream().allMatch(host::contains)) return "no NAT";
        if (v4.size() < 2) return "NAT, mapping unknown (one STUN answer)";
        return v4.stream().distinct().count() == 1 ? "NAT, endpoint-independent mapping" : "NAT, address-dependent mapping (symmetric)";
    }

    /** Whether different STUN servers saw different ports: a mapping per destination. */
    static boolean symmetric(List<InetSocketAddress> answers) {
        return answers.stream().filter(Objects::nonNull).map(UdpPort::normal).filter(a -> a.getAddress() instanceof Inet4Address).distinct().count() > 1;
    }

    /** STUN servers by name, every IPv4 and IPv6 address of each (resolved now; unresolvable names are skipped). */
    static List<InetSocketAddress> resolve(List<HostPort> servers) {
        var out = new ArrayList<InetSocketAddress>();
        for (var s : servers) {
            try {
                var all = InetAddress.getAllByName(s.host());
                Arrays.stream(all).filter(a -> a instanceof Inet4Address).findFirst().ifPresent(a -> out.add(new InetSocketAddress(a, s.port())));
                Arrays.stream(all).filter(a -> a instanceof Inet6Address).findFirst().ifPresent(a -> out.add(new InetSocketAddress(a, s.port())));
            } catch (UnknownHostException ignored) {}
        }
        return out;
    }
}
