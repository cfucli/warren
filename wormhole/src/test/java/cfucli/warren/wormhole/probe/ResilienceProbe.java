package cfucli.warren.wormhole.probe;

import module java.base;
import cfucli.warren.wormhole.*;

/**
 * {@code relay-drop <file> <dir> <ms>...}: both ends go only through a local relay, which cuts every connection at
 * each given time; dilation must reconnect and finish. {@code resume <file> <dir> <ms>}: cancel a transfer after
 * {@code ms}, then send again with a new code; the receiver must continue from its partial file. {@code ws-relay <file> <dir>
 * <ms>...}: the same as relay-drop through a WebSocket relay (relay-v2), as a Worker relay would be.
 */
public final class ResilienceProbe {
    public static void main(String[] args) throws Exception {
        var file = Path.of(args[1]);
        var dir = Path.of(args[2]);
        switch (args[0]) {
            case "relay-drop" -> relayDrop(file, dir, Arrays.stream(args).skip(3).mapToLong(Long::parseLong).toArray());
            case "resume" -> resume(file, dir, Long.parseLong(args[3]));
            case "ws-relay" -> wsRelay(file, dir, Arrays.stream(args).skip(3).mapToLong(Long::parseLong).toArray());
            default -> throw new IllegalArgumentException(args[0]);
        }
        System.exit(0);
    }

    static void wsRelay(Path file, Path dir, long[] cutsAt) throws Exception {
        var relay = new WsRelay();
        relay.start();
        Thread.sleep(300);
        try {
            var cfg = new WormholeConfig().direct(false).quic(false).tcpPunch(false).transitRelay("").wsRelay(relay.url());
            var w = new Wormhole(cfg);
            var t0 = System.nanoTime();
            var send = w.send(file, p -> {});
            var recv = w.receive(send.code(), dir, ResilienceProbe::print);
            for (int i = 0; i < cutsAt.length; i++) {
                Thread.sleep(Math.max(0, cutsAt[i] - (System.nanoTime() - t0) / 1_000_000));
                print("CUT every websocket (" + (i + 1) + ")");
                for (var c : relay.getConnections()) c.close();
            }
            var got = recv.await();
            send.await();
            print("WS-RELAY done in " + (System.nanoTime() - t0) / 1_000_000 + " ms, relayed " + (relay.relayed.get() >> 20) + " MiB, via "
                + got.connection() + ", sha256-equal=" + Probe.sha256(file).equals(Probe.sha256(got.path())));
            print("ATTEMPTS " + got.attempts());
        } finally {
            relay.stop(1000);
        }
    }

    static void relayDrop(Path file, Path dir, long[] cutsAt) throws Exception {
        try (var relay = new LocalRelay()) {
            var cfg = new WormholeConfig().direct(false).quic(false).tcpPunch(false).transitRelay("tcp:127.0.0.1:" + relay.port());
            var w = new Wormhole(cfg);
            var t0 = System.nanoTime();
            var send = w.send(file, p -> {});
            var recv = w.receive(send.code(), dir, ResilienceProbe::print);
            for (var at : cutsAt) {
                Thread.sleep(Math.max(0, at - (System.nanoTime() - t0) / 1_000_000));
                print("CUT every relayed connection (" + (relay.cuts + 1) + ")");
                relay.cut();
            }
            var got = recv.await();
            send.await();
            print("RELAY-DROP done in " + (System.nanoTime() - t0) / 1_000_000 + " ms, cuts " + relay.cuts + ", via " + got.connection()
                + ", sha256-equal=" + Probe.sha256(file).equals(Probe.sha256(got.path())));
            print("ATTEMPTS " + got.attempts());
        }
    }

    static void resume(Path file, Path dir, long cancelAfter) throws Exception {
        var w = new Wormhole();
        var send = w.send(file, p -> {});
        var recv = w.receive(send.code(), dir, ResilienceProbe::print);
        Thread.sleep(cancelAfter);
        print("CANCEL both ends");
        send.cancel();
        recv.cancel();
        try (var left = Files.list(dir)) {
            print("left behind: " + left.map(p -> p.getFileName() + " " + p.toFile().length()).toList());
        }
        var t0 = System.nanoTime();
        var again = w.send(file, p -> {});
        var got = w.receive(again.code(), dir, ResilienceProbe::print).await();
        again.await();
        print("RESUME second attempt " + (System.nanoTime() - t0) / 1_000_000 + " ms, file " + got.file()
            + ", sha256-equal=" + Probe.sha256(file).equals(Probe.sha256(got.path())));
    }

    static void print(Object o) {
        var s = o instanceof Progress p ? p.stage() + " " + (p.done() == null ? "" : (p.done() >> 20) + "/" + (p.total() >> 20) + " MiB ") + p.detail() : String.valueOf(o);
        if (o instanceof Progress p && p.stage() == Stage.TRANSFERRING && p.detail() != null && !p.detail().startsWith("resum") && !p.detail().contains("lost")
            && !p.detail().contains("again") && p.done() % (64L << 20) > (1 << 20)) return;
        System.out.println("[" + Instant.now().toString().substring(11, 23) + "] " + s);
    }
}
