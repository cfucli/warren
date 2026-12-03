package cfucli.warren.p2p;

import module java.base;

/**
 * Opens a port on the router in front of us, by whatever it speaks: PCP or NAT-PMP (asked of the likely gateways)
 * or UPnP IGD (found by SSDP). Mappings are short-lived and removed again on {@link #close}.
 */
public final class PortMapper implements Closeable {
    public static final Duration DISCOVER = Duration.ofMillis(2500);

    final List<Runnable> undo = new CopyOnWriteArrayList<>();
    volatile Upnp upnp;
    volatile boolean upnpSearched, pcpSilent;

    /** The first mapping that works, or null. Blocks for at most a few seconds. */
    public PortMapping map(boolean tcp, int port, int lifetimeSeconds) {
        for (var gw : pcpSilent ? List.<InetAddress>of() : Gateways.likely()) {
            try {
                var m = Pcp.map(gw, tcp, port, lifetimeSeconds);
                if (m != null) {
                    undo.add(() -> quietly(() -> Pcp.map(gw, tcp, port, 0)));
                    return m;
                }
            } catch (IOException ignored) {}
        }
        pcpSilent = true;
        try {
            var u = upnp();
            if (u == null) return null;
            var internal = Gateways.localAddressTowards(u.gateway);
            try {
                u.add(tcp, internal, port, lifetimeSeconds);
            } catch (IOException e) {
                u.add(tcp, internal, port, 0);
            }
            undo.add(() -> quietly(() -> { u.delete(tcp, port); return null; }));
            return new PortMapping().method("upnp").protocol(tcp ? "tcp" : "udp").gateway(u.gateway.getHostAddress())
                .internalPort(port).externalHost(u.externalIp()).externalPort(port).lifetimeSeconds(lifetimeSeconds);
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    synchronized Upnp upnp() throws IOException, InterruptedException {
        if (!upnpSearched) {
            upnpSearched = true;
            upnp = Upnp.discover(DISCOVER);
        }
        return upnp;
    }

    interface Action { Object run() throws Exception; }

    static void quietly(Action a) {
        try { a.run(); } catch (Exception ignored) {}
    }

    /** Removes every mapping made through this mapper. */
    @Override
    public void close() {
        for (var u : undo) u.run();
        undo.clear();
    }
}
