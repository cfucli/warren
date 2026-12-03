package cfucli.warren.p2p;

import module java.base;

/** The reading side of a {@link WsPipe}: the binary messages, in order, as one stream. */
final class WsInput extends InputStream {
    final BlockingQueue<ByteBuffer> inbox;
    ByteBuffer current = ByteBuffer.allocate(0);
    boolean ended;

    WsInput(BlockingQueue<ByteBuffer> inbox) { this.inbox = inbox; }

    boolean fill() throws IOException {
        while (!ended && !current.hasRemaining()) {
            try {
                current = inbox.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
            if (current == WsPipe.EOF) {
                ended = true;
                inbox.add(WsPipe.EOF);
            }
        }
        return !ended;
    }

    @Override
    public int read() throws IOException { return fill() ? current.get() & 0xff : -1; }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (!fill()) return -1;
        var n = Math.min(len, current.remaining());
        current.get(b, off, n);
        return n;
    }
}
