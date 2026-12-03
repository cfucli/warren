package cfucli.warren.p2p;

import module java.base;

/** Can this machine do TCP simultaneous open (on loopback), and which public STUN servers answer over TCP? */
public final class TcpPunchFeasibility {
    public static void main(String[] args) throws Exception {
        var ports = new int[2];
        for (int i = 0; i < 2; i++) try (var s = new ServerSocket(0)) { ports[i] = s.getLocalPort(); }
        var results = new ArrayList<Future<String>>();
        try (var ex = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 2; i++) {
                var me = ports[i];
                var peer = ports[1 - i];
                results.add(ex.submit(() -> punch(me, peer)));
            }
        }
        for (var r : results) System.out.println("simultaneous open: " + r.resultNow());
        for (var server : List.of("stun.cloudflare.com:3478", "stun.l.google.com:19302", "stun.nextcloud.com:443")) {
            System.out.println("STUN over TCP " + server + ": " + stunTcp(HostPort.parse(server)));
        }
        System.exit(0);
    }

    static String punch(int me, int peer) {
        for (int attempt = 0; attempt < 20; attempt++) {
            try (var s = new Socket()) {
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), me));
                s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), peer), 500);
                s.getOutputStream().write(me >> 8);
                return "connected " + me + " -> " + peer + " on attempt " + (attempt + 1) + ", read " + (s.getInputStream().read() >= 0);
            } catch (IOException e) {
                if (attempt == 19) return "failed: " + e;
            }
        }
        return "failed";
    }

    static String stunTcp(HostPort server) {
        try (var s = new Socket()) {
            s.connect(new InetSocketAddress(server.host(), server.port()), 3000);
            s.setSoTimeout(3000);
            var txid = Stun.newTransactionId();
            s.getOutputStream().write(Stun.request(txid));
            var in = new DataInputStream(s.getInputStream());
            var head = in.readNBytes(20);
            var len = (head[2] & 0xff) << 8 | head[3] & 0xff;
            var msg = ByteBuffer.allocate(20 + len).put(head).put(in.readNBytes(len)).array();
            var mapped = Stun.parse(msg, 0, msg.length, txid);
            return "local port " + s.getLocalPort() + " seen as " + mapped;
        } catch (IOException e) {
            return "no: " + e.getMessage();
        }
    }
}
