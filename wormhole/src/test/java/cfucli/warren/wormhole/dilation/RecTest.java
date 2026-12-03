package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.wormhole.json.MsgPack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RecTest {
    static final HexFormat HEX = HexFormat.of();

    @Test
    void recordsEncodeAsPythonGed() throws Exception {
        assertEquals("00", HEX.formatHex(Rec.kcm().encode()));
        assertEquals("01deadbeef", HEX.formatHex(Rec.ping(HEX.parseHex("deadbeef")).encode()));
        assertEquals("03000000010000000774657374", HEX.formatHex(Rec.open(1, 7, "test").encode()));
        assertEquals("0400000002ffffffff6869", HEX.formatHex(Rec.data(2, 0xffffffffL, "hi".getBytes()).encode()));
        assertEquals("060000002a", HEX.formatHex(Rec.ack(42).encode()));
        var back = Rec.parse(HEX.parseHex("0400000002ffffffff6869"));
        assertEquals(4294967295L, back.seq);
        assertEquals("hi", new String(back.body));
    }

    @Test
    void frameSplitsAtNoiseLimits() throws Exception {
        var a = new Noise(true, new byte[32]);
        var b = new Noise(false, new byte[32]);
        b.readHandshake(a.writeHandshake(new byte[0]));
        a.readHandshake(b.writeHandshake(new byte[0]));
        var big = new byte[Noise.MAX_PAYLOAD * 3 + 5];
        new Random(1).nextBytes(big);
        var frame = Link.encrypt(a, big);
        assertEquals(big.length + 4 * Noise.TAG, frame.length);
        assertArrayEquals(big, Link.decrypt(b, frame));
    }

    @Test
    void msgpackRoundTrip() throws Exception {
        var m = new LinkedHashMap<String, Object>();
        m.put("filename", "a.bin");
        m.put("bytes", 5_000_000_000L);
        m.put("neg", -40L);
        m.put("hash", new byte[]{1, 2, 3});
        m.put("files", List.of(List.of("src", "x.java")));
        var enc = MsgPack.write(m);
        var dec = MsgPack.readMap(enc, 0);
        assertEquals("a.bin", dec.get("filename"));
        assertEquals(5_000_000_000L, dec.get("bytes"));
        assertEquals(-40L, dec.get("neg"));
        assertArrayEquals(new byte[]{1, 2, 3}, (byte[]) dec.get("hash"));
        assertEquals(List.of(List.of("src", "x.java")), dec.get("files"));
        assertEquals("81a161c3", HEX.formatHex(MsgPack.write(Map.of("a", true))));
    }
}
