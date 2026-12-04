package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.p2p.*;

import static cfucli.warren.wormhole.json.Json.*;

/**
 * TCP hole punching for one generation, between two warren ends that both list {@code warren-tcp-punch-v1}: our
 * mapping (learned over TCP STUN, its connection kept open) goes out as a hint of that type; on the peer's, we keep
 * connecting to it from the same port while listening on it.
 */
final class GenerationTcpPunch {
    static final String TYPE = "warren-tcp-punch-v1";

    final Generation g;
    final List<InetSocketAddress> early = new ArrayList<>();
    TcpPunch punch;

    GenerationTcpPunch(Generation g) { this.g = g; }

    void start() {
        Thread.ofVirtual().name("dilation tcp punch").start(() -> {
            try {
                var p = TcpPunch.open(g.owner.paths.tcpStun, g.race, g::handshakeQuietly);
                g.open.add(p);
                if (g.closed) { p.close(); return; }
                var m = p.mapped();
                g.owner.sendHints(List.of(obj("type", TYPE, "hostname", Via.compact(m.getAddress()), "port", m.getPort(), "priority", 0.0)));
                List<InetSocketAddress> waiting;
                synchronized (this) {
                    punch = p;
                    waiting = List.copyOf(early);
                    early.clear();
                }
                for (var a : waiting) p.punch(a);
            } catch (IOException e) {
                g.owner.notices.accept("tcp punching unavailable: " + e.getMessage());
            }
        });
    }

    @SuppressWarnings("unchecked")
    void peer(List<?> hints) {
        for (var h : hints) {
            if (!(h instanceof Map<?, ?> raw) || !TYPE.equals(raw.get("type")) || !g.wanted(false)) continue;
            var m = (Map<String, Object>) raw;
            var port = num(m, "port", -1);
            var host = str(m, "hostname");
            if (host == null || port <= 0 || port > 65535) continue;
            InetSocketAddress a;
            try {
                a = new InetSocketAddress(InetAddress.ofLiteral(host), (int) port);
            } catch (IllegalArgumentException e) {
                continue;
            }
            TcpPunch p;
            synchronized (this) {
                p = punch;
                if (p == null) early.add(a);
            }
            if (p != null) p.punch(a);
        }
    }
}
