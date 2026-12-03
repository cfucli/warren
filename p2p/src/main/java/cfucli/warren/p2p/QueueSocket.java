package cfucli.warren.p2p;

import module java.base;

/**
 * A datagram socket whose packets do not touch the network directly: what is sent goes to {@code sender}, and what
 * {@link #deliver} queues is what {@code receive} returns. Lets one real socket be shared (by remote address, by
 * protocol), and lets tests put a simulated NAT in between. Kwik uses only send, receive, close and the address getters.
 */
public class QueueSocket extends DatagramSocket {
    public interface Sender { void send(DatagramPacket p) throws IOException; }

    static final DatagramPacket CLOSED = new DatagramPacket(new byte[0], 0);

    final BlockingQueue<DatagramPacket> inbox = new LinkedBlockingQueue<>(4096);
    final Sender sender;
    final InetSocketAddress local;
    volatile boolean closed;
    volatile int timeout;
    volatile Runnable onClose = () -> {};

    public QueueSocket(InetSocketAddress local, Sender sender) throws SocketException {
        super((SocketAddress) null);
        this.local = local;
        this.sender = sender;
    }

    /** Queues a received packet (copied); dropped when the queue is full, as a busy socket would. */
    public void deliver(byte[] data, int off, int len, SocketAddress from) {
        if (!closed) inbox.offer(new DatagramPacket(Arrays.copyOfRange(data, off, off + len), len, from));
    }

    public QueueSocket onClose(Runnable r) {
        onClose = r;
        return this;
    }

    @Override
    public void send(DatagramPacket p) throws IOException {
        if (closed) throw new SocketException("Socket is closed");
        sender.send(p);
    }

    @Override
    public void receive(DatagramPacket p) throws IOException {
        DatagramPacket got;
        try {
            got = timeout > 0 ? inbox.poll(timeout, TimeUnit.MILLISECONDS) : inbox.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted");
        }
        if (got == null) throw new SocketTimeoutException("Receive timed out");
        if (got == CLOSED || closed) {
            inbox.offer(CLOSED);
            throw new SocketException("Socket is closed");
        }
        var n = Math.min(got.getLength(), p.getData().length - p.getOffset());
        System.arraycopy(got.getData(), 0, p.getData(), p.getOffset(), n);
        p.setLength(n);
        p.setSocketAddress(got.getSocketAddress());
    }

    @Override public void setSoTimeout(int millis) { timeout = millis; }
    @Override public int getSoTimeout() { return timeout; }
    @Override public int getLocalPort() { return local.getPort(); }
    @Override public InetAddress getLocalAddress() { return local.getAddress(); }
    @Override public SocketAddress getLocalSocketAddress() { return local; }
    @Override public InetAddress getInetAddress() { return local.getAddress(); }
    @Override public int getReceiveBufferSize() { return 1 << 20; }
    @Override public boolean isClosed() { return closed; }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        inbox.offer(CLOSED);
        super.close();
        onClose.run();
    }
}
