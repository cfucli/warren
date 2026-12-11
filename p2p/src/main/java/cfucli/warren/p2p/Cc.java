package cfucli.warren.p2p;

import module java.base;
import tech.kwik.core.cc.AbstractCongestionController;
import tech.kwik.core.cc.CongestionControlEventListener;
import tech.kwik.core.log.Logger;
import tech.kwik.core.packet.PacketInfo;

/**
 * Congestion control for punched QUIC pipes, replacing Kwik 0.12's NewReno.
 *
 * NewReno halves its window on every loss and regains it one packet per round trip. On a long path with any
 * random loss that is fatal: measured in the loopback link rig, 1% loss at 80 ms RTT gave 0.13 MiB/s where the same
 * link without loss gave 7 MiB/s (the Reno formula, 1.22 x MSS / (RTT x sqrt(loss)), predicts exactly that), and
 * the real path to a far peer gave 0.2-0.4 MB/s. This controller follows the idea of BBR instead: it measures the
 * delivery rate and the minimum round trip time from the acknowledgements and sizes the window to a small multiple
 * of their product, so a lost packet is retransmitted by Kwik but does not shrink the window. Slow start finds the
 * rate first (window grows by the acked bytes until the delivery rate stops growing). Heavy loss (over a fifth of
 * a round) still pulls the window down, so a really congested path is not flooded.
 *
 * Kwik hard-wires its controller, so {@link #install} swaps it into a built connection with reflection; when that
 * fails the connection keeps Kwik's own.
 */
final class Cc extends AbstractCongestionController {
    static final long MSS = 1200;
    static final long MIN_WINDOW = 4 * MSS;
    static final double WINDOW_GAIN = 2.0;
    static final Duration BW_MEMORY = Duration.ofSeconds(10);
    static final Duration RTT_MEMORY = Duration.ofSeconds(30);

    private record Mark(long nanos, long delivered) {}
    private record Rate(long nanos, double bytesPerSec) {}

    private final ArrayDeque<Mark> marks = new ArrayDeque<>();
    private final ArrayDeque<Rate> rates = new ArrayDeque<>();
    private long delivered;
    private long minRttNanos = Long.MAX_VALUE;
    private long minRttAt;
    private boolean startup = true;
    private double lastRoundBw;
    private int flatRounds;
    private long roundStart;
    private long roundAcked, roundLost;
    private double haircut = 1.0;
    private long acks;

    Cc(Logger log, CongestionControlEventListener listener) { super(log, listener); }

    /** Off with -Dcfucli.warren.quic.plainreno=true, to measure Kwik's own controller. */
    static boolean enabled() { return !Boolean.getBoolean("cfucli.warren.quic.plainreno"); }

    @Override
    public synchronized void registerAcked(List<? extends PacketInfo> acked) {
        var wasLimited = congestionWindow - bytesInFlight <= 3 * MSS;
        super.registerAcked(acked);
        if (acked.isEmpty()) return;
        var now = System.nanoTime();
        var wall = Instant.now();
        long bytes = 0;
        for (var info : acked) {
            bytes += info.packet().getSize();
            var rtt = Duration.between(info.timeSent(), wall).toNanos();
            if (rtt > 0 && (rtt < minRttNanos || now - minRttAt > RTT_MEMORY.toNanos())) { minRttNanos = rtt; minRttAt = now; }
        }
        delivered += bytes;
        roundAcked += bytes;
        marks.addLast(new Mark(now, delivered));
        var span = Math.max(minRttNanos == Long.MAX_VALUE ? 0 : minRttNanos, 40_000_000L);
        while (marks.size() > 1 && now - marks.peekFirst().nanos > 2 * span) marks.removeFirst();
        for (var m : marks) {
            if (now - m.nanos >= span) {
                var rate = (delivered - m.delivered) * 1e9 / (now - m.nanos);
                rates.addLast(new Rate(now, rate));
                break;
            }
        }
        while (!rates.isEmpty() && now - rates.peekFirst().nanos > BW_MEMORY.toNanos()) rates.removeFirst();
        var bw = rates.stream().mapToDouble(Rate::bytesPerSec).max().orElse(0);

        if (roundStart == 0) roundStart = now;
        if (minRttNanos != Long.MAX_VALUE && now - roundStart >= minRttNanos) endRound(now, bw);

        if (startup) {
            if (wasLimited) congestionWindow += bytes;
        } else {
            var target = (long) (WINDOW_GAIN * bw * minRttNanos / 1e9 * haircut);
            congestionWindow = Math.max(MIN_WINDOW, target);
        }
        if (++acks % 200 == 0) log.cc("Cc cwnd " + congestionWindow + " inflight " + bytesInFlight + " bw " + (long) bw + " minRtt " + minRttNanos / 1_000_000 + " ms startup " + startup + " haircut " + haircut);
    }

    private void endRound(long now, double bw) {
        var total = roundAcked + roundLost;
        var lossRatio = total == 0 ? 0 : (double) roundLost / total;
        if (lossRatio > 0.2) haircut = Math.max(0.25, haircut * 0.7);
        else haircut = Math.min(1.0, haircut * 1.25);
        if (startup) {
            if (bw >= lastRoundBw * 1.25) { lastRoundBw = bw; flatRounds = 0; }
            else if (++flatRounds >= 3) startup = false;
            if (lossRatio > 0.2) startup = false;
        }
        roundStart = now;
        roundAcked = 0;
        roundLost = 0;
    }

    @Override
    public synchronized void registerLost(List<? extends PacketInfo> lost) {
        super.registerLost(lost);
        for (var info : lost) roundLost += info.packet().getSize();
    }

    /**
     * Swaps the controller of a Kwik connection (client or server side) for this one, keeping the bytes in flight.
     * Returns false, leaving the connection as it was, when Kwik's internals are not as expected.
     */
    static boolean install(Object connection) {
        try {
            var sender = invoke(connection, "getSender");
            var old = (AbstractCongestionController) field(sender, "congestionController");
            var recovery = field(sender, "recoveryManager");
            var fresh = new Cc((Logger) field(old, "log"), (CongestionControlEventListener) sender);
            fresh.bytesInFlight = old.getBytesInFlight();
            set(sender, "congestionController", fresh);
            set(recovery, "congestionController", fresh);
            for (var detector : (Object[]) field(recovery, "lossDetectors")) set(detector, "congestionController", fresh);
            if (failForTest) throw new IllegalStateException("forced failure");
            if (installedLogged.compareAndSet(false, true)) LOG.log(System.Logger.Level.INFO, "quic: loss-tolerant congestion controller installed");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (fallbackLogged.compareAndSet(false, true)) LOG.log(System.Logger.Level.WARNING, "quic: loss-tolerant congestion controller not installed, using Kwik's own (slower on lossy paths): " + e);
            return false;
        }
    }

    private static final System.Logger LOG = System.getLogger("cfucli.warren.quic");
    static final AtomicBoolean installedLogged = new AtomicBoolean();
    static final AtomicBoolean fallbackLogged = new AtomicBoolean();
    /** Test hook: makes install fail after the swap, to exercise the fallback. */
    static volatile boolean failForTest;

    static Object invoke(Object o, String name) throws ReflectiveOperationException {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                var m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                return m.invoke(o);
            } catch (NoSuchMethodException next) {}
        }
        throw new NoSuchMethodException(name);
    }

    static Field find(Object o, String name) throws NoSuchFieldException {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                var f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException next) {}
        }
        throw new NoSuchFieldException(name);
    }

    static Object field(Object o, String name) throws ReflectiveOperationException { return find(o, name).get(o); }

    static void set(Object o, String name, Object value) throws ReflectiveOperationException { find(o, name).set(o, value); }
}
