package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.p2p.*;
import cfucli.warren.wormhole.transit.*;

import static cfucli.warren.wormhole.json.Json.*;

/** The TCP part of one generation: our listener and hints, dials to the peer's direct hints and to relays (after a delay). */
final class GenerationTcp {
    final Generation g;
    final ServerSocket listener;
    final Set<HostPort> dialled = ConcurrentHashMap.newKeySet();
    volatile boolean peerOffersDirect;
    volatile PortMapping mapped;

    GenerationTcp(Generation g, boolean listen) throws IOException {
        this.g = g;
        this.listener = listen ? new ServerSocket(0, 50) : null;
        if (listener != null) g.open.add(listener);
    }

    /** Publishes our hints and starts accepting; our own relay is dialled after the relay delay. */
    void start() {
        if (listener != null) Thread.ofVirtual().start(this::acceptLoop);
        g.owner.sendHints(Hints.hintList(listener == null ? 0 : listener.getLocalPort(), g.owner.relay));
        if (g.owner.relay != null) dial(g.owner.relay, true, g.owner.relayDelay());
        if (listener != null && g.owner.mapper != null) Thread.ofVirtual().start(this::mapListener);
    }

    /** A port opened on the router for our listener is one more direct hint, usable by any magic-wormhole peer. */
    void mapListener() {
        var m = g.owner.mapper.map(true, listener.getLocalPort(), 3600);
        if (m == null || g.closed) return;
        mapped = m;
        g.owner.notices.accept("port mapped: " + m.describe());
        g.owner.sendHints(List.of(obj("type", "direct-tcp-v1", "priority", 0.5, "hostname", m.externalHost(), "port", m.externalPort())));
    }

    /** Accepted from a public IPv4 address while our listener has a router mapping: it came in through the mapping. */
    Via inbound(InetSocketAddress from) {
        var via = Via.direct(Transport.TCP, from, true);
        if (mapped != null && via.route() == Route.DIRECT && from.getAddress() instanceof Inet4Address) via.route(Route.MAPPED);
        return via;
    }

    void addHints(List<?> hints) {
        var theirs = new Hints();
        theirs.addHintList(hints);
        if (!theirs.direct.isEmpty()) peerOffersDirect = true;
        if (g.owner.direct) for (var hp : theirs.direct) dial(hp, false, Duration.ZERO);
        var delay = g.owner.direct || g.quic != null ? g.owner.relayDelay() : Duration.ZERO;
        for (var hp : theirs.relays) dial(hp, true, delay);
    }

    void dial(HostPort hp, boolean relay, Duration delay) {
        if (!g.wanted(relay) || !dialled.add(hp)) return;
        var a = g.race.begin(relay ? Via.relay(Transport.TCP, hp, Relays.label(hp)) : Via.direct(Transport.TCP, hp));
        Thread.ofVirtual().start(() -> {
            var s = new Socket();
            g.open.add(s);
            try {
                Thread.sleep(delay);
                if (!g.wanted(relay)) throw new IOException("not needed");
                s.connect(new InetSocketAddress(hp.host(), hp.port()), 10_000);
                if (relay) {
                    s.setSoTimeout(60_000);
                    s.getOutputStream().write(new TransitKeys(g.owner.key).relayHandshakeBytes(g.owner.side));
                    s.getOutputStream().flush();
                    var ok = s.getInputStream().readNBytes(3);
                    if (!Arrays.equals(ok, Generation.ascii("ok\n"))) throw new IOException("relay refused");
                    s.setSoTimeout(0);
                }
                g.open.remove(s);
                g.handshake(Pipe.of(s, a.via()), a);
            } catch (Exception e) {
                g.race.failed(a, e);
                Generation.quietly(s);
            }
        });
    }

    void acceptLoop() {
        while (!g.closed) {
            try {
                var s = listener.accept();
                var a = g.race.begin(inbound((InetSocketAddress) s.getRemoteSocketAddress()));
                Thread.ofVirtual().start(() -> {
                    try {
                        g.handshake(Pipe.of(s, a.via()), a);
                    } catch (Exception e) {
                        g.race.failed(a, e);
                        Generation.quietly(s);
                    }
                });
            } catch (IOException e) {
                return;
            }
        }
    }
}
