package cfucli.warren.wormhole.probe;

import module java.base;
import cfucli.warren.wormhole.dilation.*;
import cfucli.warren.wormhole.session.*;
import cfucli.warren.p2p.HostPort;

import static cfucli.warren.wormhole.json.Json.*;

/**
 * Dilation against any peer (the Python reference in src/test/python, or another of these):
 * {@code echo-server [code]} echoes every message on "echo" subchannels; {@code echo-client <code>} sends
 * messages of several sizes and checks the echoes; {@code --drop-after N} drops the connection after N echoes.
 */
public final class DilateProbe {
    static final String APPID = "lothar.com/wormhole/text-or-file-xfer";
    static final int[] SIZES = {1, 1000, 65509, 65520, 70000, 300000, 2000000};

    public static void main(String[] args) throws Exception {
        var opts = new ArrayList<>(List.of(args));
        var dropAfter = opts.contains("--drop-after") ? Integer.parseInt(opts.get(opts.indexOf("--drop-after") + 1)) : -1;
        if (dropAfter >= 0) opts.subList(opts.indexOf("--drop-after"), opts.indexOf("--drop-after") + 2).clear();
        var mode = opts.getFirst();
        var code = opts.size() > 1 ? opts.get(1) : null;
        var t0 = System.nanoTime();
        var mailbox = Mailbox.connect("ws://relay.magic-wormhole.io:4000/v1", APPID, "0.1", Duration.ofMinutes(10), DilateProbe::log);
        if (code == null) {
            var np = mailbox.allocate();
            mailbox.claimAndOpen(np);
            code = np + "-" + Codes.words(2);
            log("CODE " + code);
        } else mailbox.claimAndOpen(Codes.nameplate(code));
        var versions = new LinkedHashMap<>(Abilities.versionFields(false));
        versions.put("app_versions", obj());
        var channel = new Channel(mailbox, APPID, versions);
        channel.startPake(code);
        channel.awaitKey();
        var peer = channel.peerVersions();
        log("PEER versions " + peer);
        if (!Abilities.supported(peer)) throw new IllegalStateException("peer cannot dilate");
        var d = new Dilation(channel, HostPort.parse("tcp:transit.magic-wormhole.io:4001"), true, Duration.ofSeconds(2), DilateProbe::log).start();
        if (mode.equals("echo-server")) server(d, dropAfter);
        else client(d, dropAfter);
        for (int i = 0; i < 50 && !d.flushed(); i++) Thread.sleep(100);
        log("DONE in " + (System.nanoTime() - t0) / 1_000_000 + " ms, generations " + d.generations());
        Thread.sleep(Long.getLong("linger", 0));
        d.close();
        mailbox.close("happy");
        System.exit(0);
    }

    static void server(Dilation d, int dropAfter) throws Exception {
        var sc = d.accept("echo");
        log("ECHO-SERVER accepted, via " + d.connection());
        var n = 0;
        for (byte[] m; (m = sc.read()) != null; ) {
            sc.write(m);
            if (++n == dropAfter) { log("dropping the connection on purpose"); d.dropConnection(); }
        }
        log("ECHO-SERVER closed after " + n + " messages");
        sc.close();
    }

    static void client(Dilation d, int dropAfter) throws Exception {
        d.awaitConnected(Duration.ofMinutes(2));
        log("DILATED via " + d.connection());
        var sc = d.open("echo");
        var sent = new ArrayList<String>();
        for (int i = 0; i < SIZES.length; i++) {
            var msg = new byte[SIZES[i]];
            for (int j = 0; j < msg.length; j++) msg[j] = (byte) ((i * 7 + j) % 251);
            sent.add(sha(msg));
            sc.write(msg);
        }
        for (int i = 0; i < SIZES.length; i++) {
            var back = sc.read(Duration.ofMinutes(3));
            if (back == null) throw new IllegalStateException("no echo for message " + i);
            log("ECHO-CLIENT got " + back.length + " bytes " + (sha(back).equals(sent.get(i)) ? "ok" : "MISMATCH"));
            if (i + 1 == dropAfter) { log("dropping the connection on purpose"); d.dropConnection(); }
        }
        sc.close();
        while (sc.read(Duration.ofSeconds(10)) != null) {}
    }

    static String sha(byte[] b) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }

    static void log(String s) { System.out.println("[" + Instant.now().toString().substring(11, 23) + "] " + s); }
}
