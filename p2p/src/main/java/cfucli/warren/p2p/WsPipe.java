package cfucli.warren.p2p;

import module java.base;
import module java.net.http;

/**
 * A byte stream over a WebSocket: what is written goes out as binary messages, what arrives in binary messages is
 * read back in order, message boundaries carrying no meaning. This is how magic-wormhole's relay-v2 "websocket" hints
 * reach a transit relay (a Cloudflare Worker can take WebSockets, not raw TCP).
 */
public final class WsPipe {
    static final ByteBuffer EOF = ByteBuffer.allocate(0);

    private WsPipe() {}

    public static Pipe connect(URI url, Via via, Duration timeout) throws IOException {
        var inbox = new LinkedBlockingQueue<ByteBuffer>();
        var listener = new WsListener(inbox);
        WebSocket ws;
        try {
            var b = HttpClient.newBuilder().connectTimeout(timeout).build().newWebSocketBuilder().connectTimeout(timeout);
            WsAuth.bearerFor(url).ifPresent(t -> b.header("Authorization", "Bearer " + t));
            ws = b.buildAsync(url, listener).get(timeout.toMillis() + 1000, TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException("could not open " + url + ": " + (e.getCause() == null ? e : e.getCause()).getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
        return new Pipe(new WsInput(inbox), new WsOutput(ws), () -> ws.sendClose(WebSocket.NORMAL_CLOSURE, "").exceptionally(t -> null), via);
    }
}
