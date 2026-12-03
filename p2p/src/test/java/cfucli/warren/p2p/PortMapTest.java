package cfucli.warren.p2p;

import module java.base;
import module jdk.httpserver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** PCP, the NAT-PMP fallback and UPnP's SOAP calls against fake gateways on loopback. */
class PortMapTest {
    @Test
    void pcpMapping() throws Exception {
        try (var gw = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            serveOnce(gw, req -> {
                assertEquals(2, req[0]);
                var answer = ByteBuffer.allocate(60).put((byte) 2).put((byte) 0x81).put((byte) 0).put((byte) 0).putInt(600).putInt(1)
                    .put(new byte[12]).put(req, 24, 12).put((byte) 6).put(new byte[3]).putShort((short) 4000).putShort((short) 41000)
                    .put(new byte[10]).put((byte) 0xff).put((byte) 0xff).put(new byte[]{(byte) 203, 0, 113, 7}).array();
                return List.of(answer);
            });
            var m = Pcp.map(new InetSocketAddress(InetAddress.getLoopbackAddress(), gw.getLocalPort()), true, 4000, 600);
            assertEquals("pcp tcp 203.0.113.7:41000 -> :4000 (600 s, via 127.0.0.1)", m.describe());
        }
    }

    @Test
    void natPmpFallback() throws Exception {
        try (var gw = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            serveOnce(gw, req -> List.of(new byte[]{0, (byte) (128 + req[1]), 0, 1, 0, 0, 0, 1}));
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(300);
                    serveOnce(gw, req -> List.of(ByteBuffer.allocate(16).put((byte) 0).put((byte) 130).putShort((short) 0).putInt(1)
                        .putShort((short) 4000).putShort((short) 42000).putInt(600).array()));
                    Thread.sleep(300);
                    serveOnce(gw, req -> List.of(new byte[]{0, (byte) 128, 0, 0, 0, 0, 0, 1, (byte) 198, 51, 100, 9}));
                } catch (Exception ignored) {}
            });
            var m = Pcp.map(new InetSocketAddress(InetAddress.getLoopbackAddress(), gw.getLocalPort()), true, 4000, 600);
            assertEquals("nat-pmp tcp 198.51.100.9:42000 -> :4000 (600 s, via 127.0.0.1)", m.describe());
        }
    }

    @Test
    void upnpSoap() throws Exception {
        var calls = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/desc.xml", x -> reply(x, "<root><device><serviceList><service><serviceType>urn:schemas-upnp-org:service:"
            + "WANIPConnection:1</serviceType><controlURL>/ctl/IPConn</controlURL></service></serviceList></device></root>"));
        server.createContext("/ctl/IPConn", x -> {
            calls.add(x.getRequestHeaders().getFirst("SOAPAction") + " " + new String(x.getRequestBody().readAllBytes()).replaceAll("(?s).*<u:(\\w+).*", "$1"));
            reply(x, "<s:Envelope><s:Body><u:GetExternalIPAddressResponse><NewExternalIPAddress>192.0.2.44</NewExternalIPAddress>"
                + "</u:GetExternalIPAddressResponse></s:Body></s:Envelope>");
        });
        server.start();
        try {
            var u = Upnp.service(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/desc.xml"));
            assertNotNull(u);
            u.add(true, InetAddress.getLoopbackAddress(), 4000, 600);
            assertEquals("192.0.2.44", u.externalIp());
            u.delete(true, 4000);
            assertEquals(List.of("\"urn:schemas-upnp-org:service:WANIPConnection:1#AddPortMapping\" AddPortMapping",
                "\"urn:schemas-upnp-org:service:WANIPConnection:1#GetExternalIPAddress\" GetExternalIPAddress",
                "\"urn:schemas-upnp-org:service:WANIPConnection:1#DeletePortMapping\" DeletePortMapping"), calls);
        } finally {
            server.stop(0);
        }
    }

    static void reply(HttpExchange x, String body) throws IOException {
        var b = body.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(200, b.length);
        try (var out = x.getResponseBody()) { out.write(b); }
    }

    /** Answers the next datagram on {@code gw} with what {@code answer} makes of it. */
    static void serveOnce(DatagramSocket gw, Function<byte[], List<byte[]>> answer) {
        Thread.ofVirtual().start(() -> {
            try {
                var buf = new byte[1100];
                var p = new DatagramPacket(buf, buf.length);
                gw.receive(p);
                for (var a : answer.apply(Arrays.copyOf(buf, p.getLength()))) gw.send(new DatagramPacket(a, a.length, p.getSocketAddress()));
            } catch (IOException ignored) {}
        });
    }
}
