package cfucli.warren.wormhole.probe;

import module java.base;
import cfucli.warren.p2p.WsAuth;
import cfucli.warren.wormhole.*;

/**
 * {@code <file> <dir> <ws url> <bearer>}: a whole transfer through cfucli's Worker relay only (wrangler dev is enough),
 * signed in with the given machine token, to prove the Worker speaks what warren dials.
 */
public final class WorkerRelayProbe {
    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0]);
        WsAuth.bearer(u -> Optional.of(args[3]));
        var cfg = new WormholeConfig().direct(false).quic(false).tcpPunch(false).transitRelay("").wsRelay(args[2]);
        var w = new Wormhole(cfg);
        var t0 = System.nanoTime();
        var send = w.send(file, p -> {});
        var got = w.receive(send.code(), Path.of(args[1]), p -> {}).await();
        send.await();
        System.out.println("WORKER-RELAY done in " + (System.nanoTime() - t0) / 1_000_000 + " ms via " + got.connection()
            + ", sha256-equal=" + Probe.sha256(file).equals(Probe.sha256(got.path())));
        System.exit(0);
    }
}
