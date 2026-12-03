package cfucli.warren.wormhole.dilation;

import module java.base;

/**
 * A durable, ordered message pipe inside the dilated connection (L5). Each {@link #write} arrives as one
 * {@link #read} on the other side; it survives the underlying connection being replaced.
 */
public final class Subchannel implements Closeable {
    static final byte[] EOF = new byte[0];

    final Dilation owner;
    final int scid;
    final String subprotocol;
    final BlockingQueue<byte[]> inbox = new LinkedBlockingQueue<>(256);
    volatile boolean localClosed, remoteClosed;

    Subchannel(Dilation owner, int scid, String subprotocol) {
        this.owner = owner;
        this.scid = scid;
        this.subprotocol = subprotocol;
    }

    public String subprotocol() { return subprotocol; }

    public void write(byte[] message) throws IOException {
        write(message, 0, message.length);
    }

    public void write(byte[] buf, int off, int len) throws IOException {
        if (localClosed || remoteClosed) throw new IOException("subchannel " + subprotocol + " is closed");
        try {
            owner.sendRecord(Rec.DATA, scid, Arrays.copyOfRange(buf, off, off + len));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted while waiting for the peer to acknowledge");
        }
    }

    /** The next message, or null once the other side has closed and everything before that was read. */
    public byte[] read() throws InterruptedException {
        var m = inbox.take();
        if (m == EOF) {
            inbox.add(EOF);
            return null;
        }
        return m;
    }

    /** Like {@link #read()}, but gives up after the timeout (returns null with {@link #isOpen()} still true). */
    public byte[] read(Duration timeout) throws InterruptedException {
        var m = inbox.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
        if (m == EOF) {
            inbox.add(EOF);
            return null;
        }
        return m;
    }

    public boolean isOpen() { return !remoteClosed && !localClosed; }

    void remoteData(byte[] data) throws InterruptedException {
        if (!remoteClosed) inbox.put(data);
    }

    void remoteClose() throws IOException, InterruptedException {
        remoteClosed = true;
        if (!localClosed) {
            localClosed = true;
            owner.sendRecord(Rec.CLOSE, scid, new byte[0]);
        }
        owner.forget(scid);
        inbox.put(EOF);
    }

    @Override
    public void close() throws IOException {
        if (localClosed) return;
        localClosed = true;
        try {
            owner.sendRecord(Rec.CLOSE, scid, new byte[0]);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
