package cfucli.warren.p2p;

import module java.base;

/** Where UDP sockets come from: the system (bound to every interface), or a test's simulated NAT. */
@FunctionalInterface
public interface UdpSockets {
    DatagramSocket open() throws IOException;

    UdpSockets SYSTEM = () -> {
        var s = new DatagramSocket(0);
        s.setReceiveBufferSize(4 << 20);
        s.setSendBufferSize(4 << 20);
        return s;
    };
}
