package cfucli.warren.wormhole.session;

import module java.base;

/** Numbered messages that may arrive out of order and in duplicate, handed out strictly as 0, 1, 2, ... */
final class Ordered {
    final TreeMap<Long, Map<String, Object>> pending = new TreeMap<>();
    long next;
    boolean failed;

    synchronized void put(long n, Map<String, Object> m) {
        if (n >= next) pending.putIfAbsent(n, m);
        notifyAll();
    }

    synchronized void fail() {
        failed = true;
        notifyAll();
    }

    synchronized Map<String, Object> take() throws InterruptedException {
        while (!pending.containsKey(next)) {
            if (failed) return Channel.FAILED;
            wait();
        }
        return pending.remove(next++);
    }
}
