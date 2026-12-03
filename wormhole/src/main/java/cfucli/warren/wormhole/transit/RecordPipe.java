package cfucli.warren.wormhole.transit;

import module java.base;
import cfucli.warren.wormhole.WormholeException;
import cfucli.warren.wormhole.crypto.SecretBox;
import cfucli.warren.p2p.Via;

/** Encrypted records over the transit socket: length, counter nonce, secretbox. */
public final class RecordPipe implements Closeable {
    static final int MAX_RECORD = 64 << 20;

    final Socket socket;
    final DataInputStream in;
    final OutputStream out;
    final SecretBox writeBox, readBox;
    final Via via;
    long writeNonce, readNonce;

    RecordPipe(Socket socket, InputStream in, TransitKeys keys, boolean sender, Via via) throws IOException {
        this.socket = socket;
        this.in = new DataInputStream(new BufferedInputStream(in, 1 << 16));
        this.out = new BufferedOutputStream(socket.getOutputStream(), 1 << 18);
        this.writeBox = new SecretBox(keys.recordKey(sender));
        this.readBox = new SecretBox(keys.recordKey(!sender));
        this.via = via;
    }

    public String description() { return via.describe(); }

    public Via via() { return via; }

    public void write(byte[] buf, int off, int len) throws IOException {
        var nonce = nonce(writeNonce++);
        var boxed = writeBox.seal(nonce, buf, off, len);
        var header = ByteBuffer.allocate(4 + SecretBox.NONCE).putInt(SecretBox.NONCE + boxed.length).put(nonce);
        out.write(header.array());
        out.write(boxed);
    }

    public void flush() throws IOException { out.flush(); }

    public byte[] read() throws IOException {
        try {
            return readRecord();
        } catch (EOFException e) {
            throw new WormholeException("the peer closed the transit connection");
        }
    }

    byte[] readRecord() throws IOException {
        var len = in.readInt();
        if (len < SecretBox.NONCE + SecretBox.TAG || len > MAX_RECORD)
            throw new WormholeException("bad transit record length " + Integer.toUnsignedString(len));
        var nonce = new byte[SecretBox.NONCE];
        in.readFully(nonce);
        if (!Arrays.equals(nonce, nonce(readNonce)))
            throw new WormholeException("transit record out of order (expected nonce " + readNonce + ")");
        readNonce++;
        var boxed = new byte[len - SecretBox.NONCE];
        in.readFully(boxed);
        try {
            return readBox.open(nonce, boxed, 0, boxed.length);
        } catch (GeneralSecurityException e) {
            throw new WormholeException("transit record did not decrypt");
        }
    }

    static byte[] nonce(long counter) {
        var n = new byte[SecretBox.NONCE];
        for (int i = 0; i < 8; i++) n[SecretBox.NONCE - 1 - i] = (byte) (counter >>> (8 * i));
        return n;
    }

    @Override
    public void close() {
        try { socket.close(); } catch (IOException ignored) {}
    }
}
