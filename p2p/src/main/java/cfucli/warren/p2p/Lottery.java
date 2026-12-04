package cfucli.warren.p2p;

import module java.base;

/**
 * The symmetric side of birthday punching (as Tailscale does it): many UDP sockets, each sending STUN binding
 * requests to the other side's server address, so that our NAT opens as many mappings towards it. The other side
 * probes random ports at our address; the first probe that lands on one of our mappings arrives on one of these
 * sockets, and that socket is the one to run the QUIC client from.
 */
final class Lottery implements Closeable {
    static final int SOCKETS = 256;
    static final Duration PUNCH_EVERY = Duration.ofSeconds(2);

    final List<DatagramSocket> sockets = new CopyOnWriteArrayList<>();
    final InetSocketAddress target;
    final CompletableFuture<DatagramSocket> winner = new CompletableFuture<>();
    volatile boolean closed;

    Lottery(UdpSockets source, InetSocketAddress target, int count) throws IOException {
        this.target = UdpPort.normal(target);
        for (int i = 0; i < count; i++) {
            var s = source.open();
            s.setSoTimeout(500);
            sockets.add(s);
            Thread.ofVirtual().name("lottery").start(() -> listen(s));
        }
    }

    void listen(DatagramSocket s) {
        var p = new DatagramPacket(new byte[1500], 1500);
        while (!closed && !winner.isDone()) {
            try {
                s.receive(p);
                if (UdpPort.normal((InetSocketAddress) p.getSocketAddress()).equals(target) && winner.complete(s)) return;
            } catch (SocketTimeoutException ignored) {
            } catch (IOException e) {
                return;
            }
        }
    }

    /** Punches until a datagram from the target arrives on one of the sockets (returned; the others are closed), or null. */
    DatagramSocket draw(Duration within) throws InterruptedException {
        var deadline = System.nanoTime() + within.toNanos();
        while (!closed && System.nanoTime() < deadline) {
            for (var s : sockets) {
                try { s.send(new DatagramPacket(Stun.request(Stun.newTransactionId()), 20, target)); } catch (IOException ignored) {}
            }
            try {
                var won = winner.get(Math.min(PUNCH_EVERY.toMillis(), Math.max(1, (deadline - System.nanoTime()) / 1_000_000)), TimeUnit.MILLISECONDS);
                sockets.remove(won);
                won.setSoTimeout(0);
                close();
                return won;
            } catch (TimeoutException ignored) {
            } catch (ExecutionException | SocketException e) {
                break;
            }
        }
        close();
        return null;
    }

    @Override
    public void close() {
        closed = true;
        for (var s : sockets) s.close();
        sockets.clear();
    }
}
