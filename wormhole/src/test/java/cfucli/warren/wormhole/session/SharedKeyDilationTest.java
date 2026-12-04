package cfucli.warren.wormhole.session;

import module java.base;
import cfucli.warren.wormhole.WrongCodeException;
import cfucli.warren.wormhole.dilation.*;
import org.junit.jupiter.api.Test;

import static cfucli.warren.wormhole.json.Json.obj;
import static org.junit.jupiter.api.Assertions.*;

class SharedKeyDilationTest {
    static final String APP = "warren.test/shared-key";

    static Map<String, Object> versions() {
        var v = new LinkedHashMap<String, Object>(Abilities.versionFields(false, false));
        v.put("app_versions", obj());
        return v;
    }

    static Channel channel(Postbox p, byte[] key) throws Exception {
        var c = new Channel(p, APP, versions());
        c.useSharedKey(key);
        return c;
    }

    @Test
    void dilatesOverAnApplicationPostboxWithoutPake() throws Exception {
        var boxes = MemoryPostbox.pair();
        var key = new SecureRandom().generateSeed(32);
        try (var a = new Dilation(channel(boxes[0], key), null, true, Duration.ofSeconds(2), null);
             var b = new Dilation(channel(boxes[1], key), null, true, Duration.ofSeconds(2), null)) {
            a.start();
            b.start();
            a.awaitConnected(Duration.ofSeconds(20));
            b.awaitConnected(Duration.ofSeconds(20));
            var out = a.open("echo");
            var in = b.accept("echo", Duration.ofSeconds(10));
            out.write("one".getBytes());
            assertEquals("one", new String(in.read(Duration.ofSeconds(10))));
            a.dropConnection();
            out.write("two".getBytes());
            assertEquals("two", new String(in.read(Duration.ofSeconds(20))));
            assertTrue(a.generations() + b.generations() > 2, "the drop should have built a second generation");
        }
    }

    @Test
    void aGenerationWithNoPathIsRetried() throws Exception {
        var boxes = MemoryPostbox.pair();
        var key = new SecureRandom().generateSeed(32);
        try (var a = new Dilation(channel(boxes[0], key), null, false, Duration.ofSeconds(2), null);
             var b = new Dilation(channel(boxes[1], key), null, false, Duration.ofSeconds(2), null)) {
            a.paths().retryEvery(Duration.ofMillis(300));
            b.paths().retryEvery(Duration.ofMillis(300));
            a.start();
            b.start();
            Thread.sleep(2500);
            assertFalse(a.connected() || b.connected());
            assertTrue(Math.min(a.generations(), b.generations()) >= 3, "generations: " + a.generations() + ", " + b.generations());
        }
    }

    @Test
    void differentKeysNeverAgree() throws Exception {
        var boxes = MemoryPostbox.pair();
        var a = channel(boxes[0], new SecureRandom().generateSeed(32));
        channel(boxes[1], new SecureRandom().generateSeed(32));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertThrows(WrongCodeException.class, a::peerVersions));
    }
}
