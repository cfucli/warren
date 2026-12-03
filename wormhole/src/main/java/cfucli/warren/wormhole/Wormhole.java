package cfucli.warren.wormhole;

import module java.base;
import cfucli.warren.p2p.UdpSockets;

/**
 * magic-wormhole file and text transfer, compatible with the official clients.
 * <pre>
 * var t = new Wormhole().send(Path.of("big.iso"), p -&gt; System.out.println(p.stage()));
 * System.out.println("code: " + t.code());   // read it out to the receiver
 * t.await();
 *
 * new Wormhole().receive("7-crossover-clockwork", Path.of("downloads"), null).await().path();
 * </pre>
 */
public final class Wormhole {
    final WormholeConfig cfg;
    UdpSockets udpSockets = UdpSockets.SYSTEM;

    public Wormhole() { this(new WormholeConfig()); }

    public Wormhole(WormholeConfig cfg) { this.cfg = cfg; }

    public WormholeConfig config() { return cfg; }

    /** Where QUIC's UDP sockets come from: the system, or a simulated NAT in tests. */
    public Wormhole udpSockets(UdpSockets sockets) {
        udpSockets = sockets;
        return this;
    }

    <F extends Flow> F wire(F flow) {
        flow.udpSockets = udpSockets;
        return flow;
    }

    /** Allocates a code (returns once it is known) and sends the file, or the directory as a zip, when the peer arrives. */
    public Transfer send(Path file, Consumer<Progress> progress) throws WormholeException {
        return wire(new SendFlow(cfg, file, null, progress)).start();
    }

    public Transfer sendText(String text, Consumer<Progress> progress) throws WormholeException {
        return wire(new SendFlow(cfg, null, text, progress)).start();
    }

    /** Receives whatever is offered under the code: a file or directory into {@code dir}, or a text ({@link Result#text()}). */
    public Transfer receive(String code, Path dir, Consumer<Progress> progress) throws WormholeException {
        return wire(new ReceiveFlow(cfg, dir, progress)).start(code);
    }
}
