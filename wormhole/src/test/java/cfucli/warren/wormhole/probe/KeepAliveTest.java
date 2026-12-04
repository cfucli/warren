package cfucli.warren.wormhole.probe;

import module java.base;
import cfucli.warren.p2p.HostPort;
import cfucli.warren.wormhole.dilation.*;
import cfucli.warren.wormhole.session.*;
import org.junit.jupiter.api.Test;

import static cfucli.warren.wormhole.json.Json.obj;
import static org.junit.jupiter.api.Assertions.*;

/** A connection that goes silent without a reset is given up after the keepalive's limit, and a new one is built. */
class KeepAliveTest {

    static Dilation end(Postbox p, byte[] key, int relayPort) throws Exception {
        var v = new LinkedHashMap<String, Object>(Abilities.versionFields(false, false));
        v.put("app_versions", obj());
        var c = new Channel(p, "warren.test/keepalive", v);
        c.useSharedKey(key);
        var d = new Dilation(c, new HostPort("127.0.0.1", relayPort), false, Duration.ZERO, null);
        d.paths().keepAlive(Duration.ofMillis(200), Duration.ofSeconds(1));
        return d;
    }

    @Test
    void aSilentConnectionIsReplacedWithinTheLimit() throws Exception {
        var boxes = MemoryPostbox.pair();
        var key = new SecureRandom().generateSeed(32);
        try (var relay = new LocalRelay(); var proxy = new StallProxy(relay.port());
             var a = end(boxes[0], key, proxy.port()); var b = end(boxes[1], key, proxy.port())) {
            a.start();
            b.start();
            a.awaitConnected(Duration.ofSeconds(20));
            var out = a.open("echo");
            var in = b.accept("echo", Duration.ofSeconds(10));
            out.write("before".getBytes());
            assertEquals("before", new String(in.read(Duration.ofSeconds(10))));
            var before = a.generations() + b.generations();
            proxy.stall();
            var t = System.nanoTime();
            out.write("after".getBytes());
            assertEquals("after", new String(in.read(Duration.ofSeconds(10))), "the record must arrive over the next connection");
            var secs = (System.nanoTime() - t) / 1e9;
            assertTrue(a.generations() + b.generations() > before, "a new generation should have been built");
            assertTrue(secs < 5, "took " + secs + " s");
        }
    }
}
