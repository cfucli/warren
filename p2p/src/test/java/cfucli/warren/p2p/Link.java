package cfucli.warren.p2p;

import module java.base;

/**
 * A simulated network link on loopback for throughput tests: a UDP proxy and a TCP proxy that delay every packet
 * (or chunk) by a one-way delay, optionally squeeze them through a bandwidth cap with a bounded queue (UDP drops
 * what does not fit, as a router does), and optionally drop a fraction at random.
 */
final class Link {
    final long delayNanos;
    final long bytesPerSecond; // 0 = unlimited
    final long queueBytes;
    final double loss;

    Link(int oneWayDelayMillis, long bytesPerSecond, double loss) {
        this.delayNanos = oneWayDelayMillis * 1_000_000L;
        this.bytesPerSecond = bytesPerSecond;
        this.queueBytes = bytesPerSecond == 0 ? Long.MAX_VALUE : Math.max(64 << 10, bytesPerSecond / 10);
        this.loss = loss;
    }

    /** One direction: a timed queue. Release time = serialisation at the cap (tail drop when the queue is full) + delay. */
    final class Lane {
        record Item(long at, byte[] data) {}
        final PriorityBlockingQueue<Item> q = new PriorityBlockingQueue<>(64, Comparator.comparingLong(Item::at));
        final Random rnd = new Random(1);
        long free = System.nanoTime();
        final boolean droppable;
        final Consumer<byte[]> out;
        volatile boolean closed;

        Lane(boolean droppable, Consumer<byte[]> out) {
            this.droppable = droppable;
            this.out = out;
            Thread.ofPlatform().daemon().start(this::run);
        }

        long count;
        final String name = "lane" + System.identityHashCode(this) % 1000;
        synchronized void put(byte[] d) {
            count++;
            if (Boolean.getBoolean("link.debug") && count % 2000 == 0) System.err.println(name + " pkts " + count + " queued " + q.size() + " t=" + System.nanoTime() / 1_000_000 % 100000);
            var now = System.nanoTime();
            if (droppable && loss > 0 && rnd.nextDouble() < loss) return;
            long release = now;
            if (bytesPerSecond > 0) {
                var backlog = Math.max(0, free - now) * bytesPerSecond / 1_000_000_000L;
                if (droppable && backlog + d.length > queueBytes) return;
                free = Math.max(free, now) + d.length * 1_000_000_000L / bytesPerSecond;
                release = free;
            }
            q.add(new Item(release + delayNanos, d));
        }

        void run() {
            try {
                while (!closed) {
                    var it = q.take();
                    var wait = it.at - System.nanoTime();
                    if (wait > 0) {
                        var other = q.peek();
                        if (other != null && other.at < it.at) { q.add(it); continue; }
                        LockSupport.parkNanos(wait);
                        if (it.at - System.nanoTime() > 0 && q.peek() != null && q.peek().at < it.at) { q.add(it); continue; }
                    }
                    out.accept(it.data);
                }
            } catch (InterruptedException ignored) {}
        }
    }

    /**
     * Two datagram sockets joined by this link, in process (no kernel UDP between them, so the test measures the
     * protocol and the link, not the loopback stack): what one sends arrives at the other after the delay.
     */
    QueueSocket[] pair() throws SocketException {
        var a = new InetSocketAddress(InetAddress.getLoopbackAddress(), 41001);
        var b = new InetSocketAddress(InetAddress.getLoopbackAddress(), 41002);
        var qa = new QueueSocket[1];
        var qb = new QueueSocket[1];
        var toB = new Lane(true, d -> qb[0].deliver(d, 0, d.length, a));
        var toA = new Lane(true, d -> qa[0].deliver(d, 0, d.length, b));
        qa[0] = new QueueSocket(a, p -> toB.put(Arrays.copyOfRange(p.getData(), p.getOffset(), p.getOffset() + p.getLength())));
        qb[0] = new QueueSocket(b, p -> toA.put(Arrays.copyOfRange(p.getData(), p.getOffset(), p.getOffset() + p.getLength())));
        return new QueueSocket[] {qa[0], qb[0]};
    }

    /** TCP proxy with the same delay and cap (never drops; TCP would only retransmit). */
    final class Tcp implements Closeable {
        final ServerSocket front;
        final InetSocketAddress server;

        Tcp(InetSocketAddress server) throws IOException {
            this.server = server;
            front = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread.ofPlatform().daemon().start(() -> {
                try {
                    while (true) {
                        var c = front.accept();
                        var s = new Socket(server.getAddress(), server.getPort());
                        pump(c, s);
                        pump(s, c);
                    }
                } catch (IOException ignored) {}
            });
        }

        int port() { return front.getLocalPort(); }

        void pump(Socket from, Socket to) {
            var lane = new Lane(false, d -> {
                try {
                    if (d.length == 0) to.shutdownOutput(); else to.getOutputStream().write(d);
                } catch (IOException ignored) {}
            });
            Thread.ofPlatform().daemon().start(() -> {
                var b = new byte[16384];
                try {
                    int n;
                    while ((n = from.getInputStream().read(b)) > 0) {
                        // keep the proxy's own buffering small so the end-to-end window stays honest
                        while (lane.q.size() > 64) Thread.sleep(1);
                        lane.put(Arrays.copyOf(b, n));
                    }
                    lane.put(new byte[0]);
                } catch (IOException | InterruptedException ignored) {}
            });
        }

        @Override public void close() throws IOException { front.close(); }
    }
}
