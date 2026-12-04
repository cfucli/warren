package cfucli.warren.wormhole.probe;

import module java.base;
import cfucli.warren.p2p.*;
import cfucli.warren.p2p.SimNat.*;
import cfucli.warren.wormhole.*;

/**
 * A dilated transfer between two ends of this library, each behind its own simulated NAT, with TCP and relays off so
 * that only QUIC with hole punching can carry it. {@code NatProbe <file> <dir> <natA> <natB>}, a NAT being
 * {@code none}, {@code cone} (endpoint-independent both ways), {@code addr}, {@code port} (endpoint-independent mapping,
 * address- or address-and-port-dependent filtering) or {@code sym} (symmetric, port-dependent filtering).
 * The mailbox is the public one. {@code --relay-first}: a local relay that wins at once, so that QUIC must take over from it.
 */
public final class NatProbe {
    public static void main(String[] args) throws Exception {
        var relayFirst = List.of(args).contains("--relay-first");
        args = Arrays.stream(args).filter(a -> !a.equals("--relay-first")).toArray(String[]::new);
        var file = Path.of(args[0]);
        var dir = Path.of(args[1]);
        try (var stun1 = new StunServer(); var stun2 = new StunServer(); var relay = new LocalRelay()) {
            var cfg = new WormholeConfig().direct(false).tcpPunch(false).relay(relayFirst).connectTimeoutSeconds(30)
                .stunServers(stun1.address() + "," + stun2.address());
            if (relayFirst) cfg.transitRelay("tcp:127.0.0.1:" + relay.port()).relayDelayMillis(0).quicRelayDelayMillis(0);
            var sender = new Wormhole(cfg).udpSockets(nat(args[2]));
            var receiver = new Wormhole(cfg).udpSockets(nat(args[3]));
            var t0 = System.nanoTime();
            var send = sender.send(file, p -> {});
            var recv = receiver.receive(send.code(), dir, p -> {
                if (p.stage() != Stage.TRANSFERRING || p.detail() != null && p.detail().contains("better path")) System.out.println("  " + p.stage() + "  " + p.detail());
            });
            try {
                var got = recv.await();
                send.await();
                var same = Probe.sha256(file).equals(Probe.sha256(got.path()));
                System.out.printf("NAT %s -> %s: %d bytes in %.1f s, route %s, sha256-equal=%s%n", args[2], args[3], got.bytes(),
                    (System.nanoTime() - t0) / 1e9, got.route(), same);
                System.out.println("ATTEMPTS " + got.attempts());
                Files.deleteIfExists(got.path());
            } catch (WormholeException e) {
                System.out.printf("NAT %s -> %s: failed after %.1f s: %s%n", args[2], args[3], (System.nanoTime() - t0) / 1e9, e.getMessage());
                send.cancel();
            }
        }
        System.exit(0);
    }

    static UdpSockets nat(String kind) {
        return switch (kind) {
            case "none" -> UdpSockets.SYSTEM;
            case "cone" -> new SimNat(Mapping.ENDPOINT_INDEPENDENT, Filtering.ENDPOINT_INDEPENDENT);
            case "addr" -> new SimNat(Mapping.ENDPOINT_INDEPENDENT, Filtering.ADDRESS_DEPENDENT);
            case "port" -> new SimNat(Mapping.ENDPOINT_INDEPENDENT, Filtering.ADDRESS_AND_PORT_DEPENDENT);
            case "sym" -> new SimNat(Mapping.ADDRESS_AND_PORT_DEPENDENT, Filtering.ADDRESS_AND_PORT_DEPENDENT);
            default -> throw new IllegalArgumentException("unknown NAT " + kind);
        };
    }
}
