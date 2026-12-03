package cfucli.warren.wormhole.probe;

import module java.base;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;

/**
 * A transit relay over WebSockets on 127.0.0.1, as a Worker relay would be: each side sends
 * {@code please relay <token> for side <side>\n} in binary messages; two sides with the same token and different
 * sides are paired, both get {@code ok\n}, and from then on every binary message is passed to the other.
 */
final class WsRelay extends WebSocketServer {
    final Map<WebSocket, ByteArrayOutputStream> pending = new ConcurrentHashMap<>();
    final Map<String, WebSocket> waiting = new ConcurrentHashMap<>();
    final Map<WebSocket, WebSocket> partner = new ConcurrentHashMap<>();
    final AtomicLong relayed = new AtomicLong();

    WsRelay() {
        super(new InetSocketAddress("127.0.0.1", 0));
        setReuseAddr(true);
    }

    String url() { return "ws://127.0.0.1:" + getPort() + "/v1"; }

    @Override public void onOpen(WebSocket ws, ClientHandshake h) { pending.put(ws, new ByteArrayOutputStream()); }

    @Override public void onMessage(WebSocket ws, String text) { ws.close(1003, "binary only"); }

    @Override
    public void onMessage(WebSocket ws, ByteBuffer data) {
        var other = partner.get(ws);
        if (other != null) {
            relayed.addAndGet(data.remaining());
            other.send(data);
            return;
        }
        var buf = pending.get(ws);
        if (buf == null) return;
        buf.writeBytes(Arrays.copyOfRange(data.array(), data.arrayOffset() + data.position(), data.arrayOffset() + data.limit()));
        var bytes = buf.toByteArray();
        var nl = -1;
        for (int i = 0; i < bytes.length; i++) if (bytes[i] == '\n') { nl = i; break; }
        if (nl < 0) return;
        var m = Pattern.compile("please relay (\\w+) for side (\\w+)").matcher(new String(bytes, 0, nl, StandardCharsets.US_ASCII));
        if (!m.matches()) { ws.close(1008, "bad handshake"); return; }
        pending.remove(ws);
        var rest = Arrays.copyOfRange(bytes, nl + 1, bytes.length);
        pair(ws, m.group(1), m.group(2), rest);
    }

    synchronized void pair(WebSocket ws, String token, String side, byte[] rest) {
        var key = token;
        var other = waiting.remove(key);
        if (other == null || side.equals(other.getAttachment())) {
            ws.setAttachment(side);
            waiting.put(key, ws);
            return;
        }
        partner.put(ws, other);
        partner.put(other, ws);
        var ok = "ok\n".getBytes(StandardCharsets.US_ASCII);
        ws.send(ok);
        other.send(ok);
        if (rest.length > 0) other.send(rest);
    }

    @Override
    public void onClose(WebSocket ws, int code, String reason, boolean remote) {
        pending.remove(ws);
        waiting.values().remove(ws);
        var other = partner.remove(ws);
        if (other != null) { partner.remove(other); other.close(); }
    }

    @Override public void onError(WebSocket ws, Exception e) {}

    @Override public void onStart() {}
}
