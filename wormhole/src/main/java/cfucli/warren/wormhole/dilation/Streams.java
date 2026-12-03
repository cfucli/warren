package cfucli.warren.wormhole.dilation;

import module java.base;

/**
 * L4: sequenced OPEN/DATA/CLOSE records kept until ACKed and re-sent in order on every new connection,
 * plus the inbound watermark that makes delivery at-most-once and in order. The queue is bounded in bytes,
 * so a writer waits for ACKs instead of queueing a whole file in memory.
 */
final class Streams {
    static final long WINDOW = 16L << 20;

    final ArrayDeque<Rec> unacked = new ArrayDeque<>();
    long nextSeq, queuedBytes, highestInbound = -1;
    Link link;
    boolean stopped;

    synchronized void send(byte type, int scid, byte[] body) throws InterruptedException, IOException {
        while (queuedBytes > WINDOW && !stopped) wait();
        if (stopped) throw new IOException("the dilated connection is closed");
        var r = new Rec(type, scid, nextSeq++, body);
        unacked.add(r);
        queuedBytes += body.length + 9;
        if (link != null) link.send(r);
    }

    synchronized void use(Link l) {
        link = l;
        if (l != null) for (var r : unacked) l.send(r);
    }

    synchronized void acked(long seq) {
        while (!unacked.isEmpty() && unacked.peekFirst().seq <= seq) queuedBytes -= unacked.pollFirst().body.length + 9;
        notifyAll();
    }

    /** True if this sequenced record is new; it is ACKed either way. */
    synchronized boolean inbound(Rec r) {
        if (link != null) link.send(Rec.ack(r.seq));
        if (r.seq <= highestInbound) return false;
        highestInbound = r.seq;
        return true;
    }

    synchronized void stop() {
        stopped = true;
        notifyAll();
    }

    synchronized boolean idle() { return unacked.isEmpty(); }
}
