package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.p2p.Via;

/**
 * One L2/L3 connection after the handshake: frames of a 4-byte big-endian length followed by one or more
 * Noise transport messages (plaintext split at 65519 bytes, ciphertext at 65535), each frame one record.
 */
final class Link implements Closeable {
    final Socket socket;
    final DataInputStream in;
    final OutputStream out;
    final Noise noise;
    final Via via;
    final String description;
    volatile boolean closed;

    Link(Socket socket, InputStream in, Noise noise, Via via) throws IOException {
        this.socket = socket;
        this.in = new DataInputStream(new BufferedInputStream(in, 1 << 17));
        this.out = new BufferedOutputStream(socket.getOutputStream(), 1 << 17);
        this.noise = noise;
        this.via = via;
        this.description = via.describe();
    }

    static final Rec STOP = Rec.kcm();
    static final boolean DEBUG = Boolean.getBoolean("cfucli.warren.debug");
    final BlockingQueue<Rec> outbox = new LinkedBlockingQueue<>();
    volatile long lastHeard = System.currentTimeMillis();

    /** Starts the writer thread: records are written in the order {@link #send} was called, never blocking the caller. */
    Link start(Consumer<Link> onFailure) {
        // platform threads for socket loops: a virtual thread blocked in a large write on Windows can miss its wake-up (JDK-8334574)
        Thread.ofPlatform().daemon().name("dilation writer").start(() -> {
            try {
                while (true) {
                    var r = outbox.take();
                    if (r == STOP) return;
                    if (DEBUG) System.err.println("  >> " + r);
                    writeFrame(out, encrypt(noise, r.encode()));
                    if (outbox.isEmpty()) out.flush();
                    if (DEBUG) System.err.println("  >> written " + r.type + " seq=" + r.seq);
                }
            } catch (IOException | InterruptedException e) {
                close();
                onFailure.accept(this);
            }
        });
        return this;
    }

    void send(Rec r) {
        if (!closed) outbox.add(r);
    }

    /** Before the writer runs (handshake and KCM): write and flush now. */
    void sendNow(Rec r) throws IOException {
        writeFrame(out, encrypt(noise, r.encode()));
        out.flush();
    }

    Rec read() throws IOException {
        var r = Rec.parse(decrypt(noise, readFrame(in)));
        if (DEBUG) System.err.println("  << " + r);
        lastHeard = System.currentTimeMillis();
        return r;
    }

    static byte[] encrypt(Noise noise, byte[] plain) throws IOException {
        try {
            if (plain.length <= Noise.MAX_PAYLOAD) return noise.encrypt(plain, 0, plain.length);
            var out = new ByteArrayOutputStream(plain.length + (plain.length / Noise.MAX_PAYLOAD + 1) * Noise.TAG);
            for (int off = 0; off < plain.length; off += Noise.MAX_PAYLOAD)
                out.writeBytes(noise.encrypt(plain, off, Math.min(Noise.MAX_PAYLOAD, plain.length - off)));
            return out.toByteArray();
        } catch (GeneralSecurityException e) {
            throw new IOException("noise encryption failed", e);
        }
    }

    static byte[] decrypt(Noise noise, byte[] frame) throws IOException {
        try {
            if (frame.length <= Noise.MAX_MESSAGE) return noise.decrypt(frame, 0, frame.length);
            var out = new ByteArrayOutputStream(frame.length);
            for (int off = 0; off < frame.length; off += Noise.MAX_MESSAGE)
                out.writeBytes(noise.decrypt(frame, off, Math.min(Noise.MAX_MESSAGE, frame.length - off)));
            return out.toByteArray();
        } catch (GeneralSecurityException e) {
            throw new IOException("dilation frame did not decrypt", e);
        }
    }

    static void writeFrame(OutputStream out, byte[] frame) throws IOException {
        out.write(ByteBuffer.allocate(4).putInt(frame.length).array());
        out.write(frame);
    }

    static byte[] readFrame(DataInputStream in) throws IOException {
        var len = in.readInt();
        if (len < 0 || len > (64 << 20)) throw new IOException("dilation frame too large: " + Integer.toUnsignedString(len));
        var frame = new byte[len];
        in.readFully(frame);
        return frame;
    }

    @Override
    public void close() {
        closed = true;
        outbox.add(STOP);
        try { socket.close(); } catch (IOException ignored) {}
    }
}
