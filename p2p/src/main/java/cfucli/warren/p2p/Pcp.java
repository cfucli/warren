package cfucli.warren.p2p;

import module java.base;

/**
 * PCP (RFC 6887) MAP requests to the gateway on UDP 5351, falling back to NAT-PMP (RFC 6886) when the gateway
 * answers that it speaks only version 0. A lifetime of 0 removes a mapping.
 */
final class Pcp {
    static final int PORT = 5351, TCP = 6, UDP = 17;

    private Pcp() {}

    static PortMapping map(InetAddress gateway, boolean tcp, int internalPort, int lifetime) throws IOException {
        return map(new InetSocketAddress(gateway, PORT), tcp, internalPort, lifetime);
    }

    static PortMapping map(InetSocketAddress at, boolean tcp, int internalPort, int lifetime) throws IOException {
        var gateway = at.getAddress();
        try (var s = new DatagramSocket()) {
            s.connect(at);
            var client = s.getLocalAddress();
            var nonce = new byte[12];
            new SecureRandom().nextBytes(nonce);
            var answer = ask(s, pcpRequest(client, nonce, tcp, internalPort, lifetime));
            if (answer != null && answer.length >= 4 && answer[0] == 2) return pcpResult(answer, gateway, tcp, internalPort);
            if (answer != null && answer.length >= 4 && answer[0] == 0 && (answer[2] << 8 | answer[3] & 0xff) == 1) {
                var pmp = ask(s, natPmpRequest(tcp, internalPort, lifetime));
                var ext = ask(s, new byte[]{0, 0});
                if (pmp != null && ext != null) return natPmpResult(pmp, ext, gateway, tcp, internalPort);
            }
            return null;
        }
    }

    static byte[] pcpRequest(InetAddress client, byte[] nonce, boolean tcp, int port, int lifetime) {
        var mapped = new byte[16];
        mapped[10] = mapped[11] = (byte) 0xff;
        System.arraycopy(client.getAddress(), 0, mapped, 12, 4);
        var anyV4 = new byte[16];
        anyV4[10] = anyV4[11] = (byte) 0xff;
        return ByteBuffer.allocate(60).put((byte) 2).put((byte) 1).putShort((short) 0).putInt(lifetime).put(mapped)
            .put(nonce).put((byte) (tcp ? TCP : UDP)).put(new byte[3]).putShort((short) port).putShort((short) port).put(anyV4).array();
    }

    static PortMapping pcpResult(byte[] a, InetAddress gateway, boolean tcp, int port) throws IOException {
        if (a.length < 60 || (a[1] & 0xff) != 0x81) throw new IOException("unexpected PCP answer");
        if (a[3] != 0) throw new IOException("PCP refused, result code " + a[3]);
        var b = ByteBuffer.wrap(a);
        var lifetime = b.getInt(4);
        var extPort = b.getShort(24 + 18) & 0xffff;
        var ext = InetAddress.getByAddress(Arrays.copyOfRange(a, 24 + 20 + 12, 24 + 36));
        return mapping("pcp", gateway, tcp, port, ext, extPort, lifetime);
    }

    static byte[] natPmpRequest(boolean tcp, int port, int lifetime) {
        return ByteBuffer.allocate(12).put((byte) 0).put((byte) (tcp ? 2 : 1)).putShort((short) 0)
            .putShort((short) port).putShort((short) port).putInt(lifetime).array();
    }

    static PortMapping natPmpResult(byte[] map, byte[] ext, InetAddress gateway, boolean tcp, int port) throws IOException {
        var m = ByteBuffer.wrap(map);
        var e = ByteBuffer.wrap(ext);
        if (map.length < 16 || m.getShort(2) != 0) throw new IOException("NAT-PMP refused, result code " + m.getShort(2));
        if (ext.length < 12 || e.getShort(2) != 0) throw new IOException("NAT-PMP gave no external address");
        var address = InetAddress.getByAddress(Arrays.copyOfRange(ext, 8, 12));
        return mapping("nat-pmp", gateway, tcp, port, address, m.getShort(10) & 0xffff, m.getInt(12));
    }

    static PortMapping mapping(String method, InetAddress gateway, boolean tcp, int port, InetAddress ext, int extPort, int lifetime) {
        return new PortMapping().method(method).protocol(tcp ? "tcp" : "udp").gateway(gateway.getHostAddress()).internalPort(port)
            .externalHost(ext.getHostAddress()).externalPort(extPort).lifetimeSeconds(lifetime);
    }

    /** Sends and waits for an answer, retransmitting at 250, 500, 1000 ms; null when the gateway stays silent. */
    static byte[] ask(DatagramSocket s, byte[] request) throws IOException {
        var buf = new byte[1100];
        for (int wait = 250; wait <= 1000; wait *= 2) {
            s.send(new DatagramPacket(request, request.length));
            s.setSoTimeout(wait);
            try {
                var p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                return Arrays.copyOf(buf, p.getLength());
            } catch (SocketTimeoutException ignored) {
            } catch (PortUnreachableException e) {
                return null;
            }
        }
        return null;
    }
}
