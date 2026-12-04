package cfucli.warren.p2p;

import module java.base;
import module java.net.http;

/**
 * The writing side of a {@link WsPipe}: bytes collect in a buffer and go out as one binary message per flush (or per
 * 1 MiB). Large messages because a Cloudflare relay is billed per incoming message, not per byte.
 */
final class WsOutput extends OutputStream {
    static final int CHUNK = 1 << 20;

    final WebSocket ws;
    final ByteArrayOutputStream buffer = new ByteArrayOutputStream(CHUNK);

    WsOutput(WebSocket ws) { this.ws = ws; }

    @Override
    public synchronized void write(int b) throws IOException {
        buffer.write(b);
        if (buffer.size() >= CHUNK) flush();
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            var n = Math.min(len, CHUNK - buffer.size());
            buffer.write(b, off, n);
            off += n;
            len -= n;
            if (buffer.size() >= CHUNK) flush();
        }
    }

    @Override
    public synchronized void flush() throws IOException {
        if (buffer.size() == 0) return;
        var data = ByteBuffer.wrap(buffer.toByteArray());
        buffer.reset();
        try {
            ws.sendBinary(data, true).get();
        } catch (ExecutionException e) {
            throw new IOException("websocket send failed: " + e.getCause().getMessage(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
    }
}
