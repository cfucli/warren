package cfucli.warren.wormhole.session;

import module java.base;

/** Two ends of an in-memory postbox, as an application's own path between peers would be. */
public final class MemoryPostbox implements Postbox {
    final String side = HexFormat.of().formatHex(new SecureRandom().generateSeed(5));
    final BlockingQueue<Map<String, Object>> inbox = new LinkedBlockingQueue<>();
    MemoryPostbox peer;

    public static MemoryPostbox[] pair() {
        var a = new MemoryPostbox();
        var b = new MemoryPostbox();
        a.peer = b;
        b.peer = a;
        return new MemoryPostbox[] {a, b};
    }

    @Override
    public String side() { return side; }

    @Override
    public void add(String phase, byte[] body) {
        peer.inbox.add(Map.of("side", side, "phase", phase, "body", HexFormat.of().formatHex(body)));
    }

    @Override
    public Map<String, Object> next() throws InterruptedException { return inbox.take(); }
}
