package cfucli.warren.p2p;

import module java.base;

/** A byte stream to the peer, whatever carries it (a TCP socket, a QUIC stream, a relay), and how it was made. */
public final class Pipe implements Closeable {
    final InputStream in;
    final OutputStream out;
    final Closeable resource;
    final Via via;
    volatile boolean closed;

    public Pipe(InputStream in, OutputStream out, Closeable resource, Via via) {
        this.in = in;
        this.out = out;
        this.resource = resource;
        this.via = via;
    }

    public static Pipe of(Socket s, Via via) throws IOException {
        s.setTcpNoDelay(true);
        return new Pipe(s.getInputStream(), s.getOutputStream(), s, via);
    }

    public InputStream in() { return in; }

    public OutputStream out() { return out; }

    public Via via() { return via; }

    public boolean closed() { return closed; }

    /** Closes the pipe unless {@code done} completes first: a bound on a handshake, for any transport. */
    public Pipe closeUnlessDone(CompletableFuture<?> done, Duration within) {
        done.orTimeout(within.toMillis(), TimeUnit.MILLISECONDS).whenComplete((ok, e) -> { if (e != null) close(); });
        return this;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try { resource.close(); } catch (IOException ignored) {}
    }
}
