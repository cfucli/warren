package cfucli.warren.p2p;

import module java.base;
import module java.net.http;

/** Receives a {@link WsPipe}'s binary messages into a queue; closing or failing puts the end marker in it. */
final class WsListener implements WebSocket.Listener {
    final BlockingQueue<ByteBuffer> inbox;

    WsListener(BlockingQueue<ByteBuffer> inbox) { this.inbox = inbox; }

    @Override
    public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
        inbox.add(ByteBuffer.allocate(data.remaining()).put(data).flip());
        ws.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
        inbox.add(WsPipe.EOF);
        return null;
    }

    @Override
    public void onError(WebSocket ws, Throwable error) { inbox.add(WsPipe.EOF); }
}
