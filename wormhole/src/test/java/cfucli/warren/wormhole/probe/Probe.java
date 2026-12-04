package cfucli.warren.wormhole.probe;

import module java.base;
import cfucli.warren.wormhole.*;

/**
 * Manual probes against the real servers. Run with
 * {@code mvn -q exec:java -Dexec.args="<command> ..."}; see the README.
 */
public final class Probe {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) { usage(); return; }
        var opts = new ArrayList<>(List.of(args));
        var cfg = new WormholeConfig();
        if (opts.remove("--relay-only")) cfg.direct(false).quic(false).tcpPunch(false);
        if (opts.remove("--no-quic")) cfg.quic(false);
        if (opts.remove("--quic-only")) cfg.direct(false).relay(false).tcpPunch(false);
        if (opts.remove("--tcp-punch-only")) cfg.direct(false).relay(false).quic(false);
        if (opts.remove("--no-tcp-punch")) cfg.tcpPunch(false);
        if (opts.remove("--direct-only")) cfg.relay(false);
        var codeFile = option(opts, "--code-file");
        var mailboxUrl = option(opts, "--mailbox");
        if (mailboxUrl != null) cfg.mailboxUrl(mailboxUrl);
        var w = new Wormhole(cfg);
        switch (opts.getFirst()) {
            case "send" -> {
                var t = w.send(Path.of(opts.get(1)), Probe::print);
                announce(t.code(), codeFile);
                done(t.await());
            }
            case "send-text" -> {
                var t = w.sendText(opts.get(1), Probe::print);
                announce(t.code(), codeFile);
                done(t.await());
            }
            case "receive" -> done(w.receive(opts.get(1), Path.of(opts.get(2)), Probe::print).await());
            case "self" -> self(w, Path.of(opts.get(1)), Path.of(opts.get(2)));
            case "reconnect" -> reconnect(Path.of(opts.get(1)), Path.of(opts.get(2)), Long.parseLong(opts.get(3)));
            case "cancel" ->cancel(w, Path.of(opts.get(1)), Path.of(opts.get(2)), Long.parseLong(opts.get(3)));
            case "gen" ->gen(Path.of(opts.get(1)), Long.parseLong(opts.get(2)));
            case "sha256" -> System.out.println(sha256(Path.of(opts.get(1))));
            default -> usage();
        }
        System.exit(0);
    }

    static void usage() {
        System.out.println(String.join("\n",
            "send <file|dir> [--code-file f]   receive <code> <dir>   send-text <text>",
            "self <file> <dir>   gen <file> <MiB>   sha256 <file>",
            "options: --relay-only (no direct hints, no QUIC)  --direct-only (no relay)  --no-quic  --quic-only"));
    }

    static String option(List<String> opts, String name) {
        var i = opts.indexOf(name);
        if (i < 0) return null;
        var v = opts.get(i + 1);
        opts.remove(i + 1);
        opts.remove(i);
        return v;
    }

    static void announce(String code, String codeFile) throws IOException {
        System.out.println("CODE " + code);
        if (codeFile != null) Files.writeString(Path.of(codeFile), code);
    }

    static final Map<Stage, Long> lastPrint = new ConcurrentHashMap<>();

    static void print(Progress p) {
        var now = System.currentTimeMillis();
        if (p.stage() == Stage.TRANSFERRING && now - lastPrint.getOrDefault(Stage.TRANSFERRING, 0L) < 2000 && p.done() < p.total()) return;
        lastPrint.put(p.stage(), now);
        var pct = p.total() != null && p.total() > 0 ? " %d/%d MiB".formatted(p.done() >> 20, p.total() >> 20) : "";
        System.out.println("[" + Instant.now().toString().substring(11, 19) + "] " + p.stage() + pct + (p.detail() == null ? "" : "  " + p.detail()));
    }

    static void done(Result r) {
        var mibs = r.bytes() == null || r.millis() == 0 ? 0 : r.bytes() / 1048576.0 / (r.millis() / 1000.0);
        System.out.println("RESULT " + (r.text() != null ? "text=" + r.text() : "file=" + r.file()) + " bytes=" + r.bytes()
            + " ms=" + r.millis() + " MiB/s(overall)=" + "%.1f".formatted(mibs) + " via=" + r.connection());
        if (r.attempts() != null) System.out.println("ATTEMPTS " + r.attempts());
    }

    static void self(Wormhole w, Path file, Path dir) throws Exception {
        var t0 = System.nanoTime();
        var send = w.send(file, p -> {});
        var recv = w.receive(send.code(), dir, Probe::print);
        var got = recv.await();
        var sent = send.await();
        var secs = (System.nanoTime() - t0) / 1e9;
        var same = sha256(file).equals(sha256(got.path()));
        System.out.println("SELF code=" + send.code() + " bytes=" + sent.bytes() + " seconds=" + "%.1f".formatted(secs)
            + " MiB/s=" + "%.1f".formatted(sent.bytes() / 1048576.0 / secs) + " via=" + got.connection() + " sha256-equal=" + same);
        System.out.println("ATTEMPTS receiver " + got.attempts());
        System.out.println("ATTEMPTS sender   " + sent.attempts());
        if (!same) System.exit(1);
    }

    /** The sender reaches the mailbox server through a proxy that is cut while it waits; the receiver comes later. */
    static void reconnect(Path file, Path dir, long downMillis) throws Exception {
        try (var proxy = new DropProxy("relay.magic-wormhole.io", 4000)) {
            var senderCfg = new WormholeConfig().mailboxUrl("ws://127.0.0.1:" + proxy.port + "/v1");
            var send = new Wormhole(senderCfg).send(file, p -> System.out.println("  sender: " + p.stage() + "  " + p.detail()));
            System.out.println("RECONNECT code " + send.code() + ", cutting the sender's mailbox connection for " + downMillis + " ms");
            Thread.sleep(2000);
            proxy.cut(downMillis);
            Thread.sleep(3000);
            System.out.println("RECONNECT starting the receiver");
            var got = new Wormhole().receive(send.code(), dir, p -> {}).await();
            send.await();
            System.out.println("RECONNECT done, sha256-equal=" + sha256(file).equals(sha256(got.path())) + " via=" + got.connection());
        }
    }

    static void cancel(Wormhole w,Path file, Path dir, long afterMillis) throws Exception {
        var send = w.send(file, p -> {});
        var recv = w.receive(send.code(), dir, Probe::print);
        Thread.sleep(afterMillis);
        var t0 = System.nanoTime();
        send.cancel();
        for (var t : List.of(send, recv)) {
            try {
                t.await();
                System.out.println("CANCEL " + (t == send ? "sender" : "receiver") + " finished normally?!");
            } catch (WormholeException e) {
                System.out.println("CANCEL " + (t == send ? "sender" : "receiver") + " stopped after "
                    + (System.nanoTime() - t0) / 1_000_000 + " ms: " + e.getMessage());
            }
        }
        try (var left = Files.list(dir)) {
            System.out.println("CANCEL files left in " + dir + ": " + left.map(p -> p.getFileName().toString()).toList());
        }
    }

    static void gen(Path file, long mib) throws IOException {
        var rnd = new SplittableRandom(mib);
        var buf = new byte[1 << 20];
        try (var out = Files.newOutputStream(file)) {
            for (long i = 0; i < mib; i++) {
                for (int j = 0; j < buf.length; j += 8) {
                    var v = rnd.nextLong();
                    for (int k = 0; k < 8; k++) buf[j + k] = (byte) (v >>> (8 * k));
                }
                out.write(buf);
            }
        }
    }

    static String sha256(Path file) throws Exception {
        var md = MessageDigest.getInstance("SHA-256");
        try (var in = new DigestInputStream(Files.newInputStream(file), md)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(md.digest());
    }
}
