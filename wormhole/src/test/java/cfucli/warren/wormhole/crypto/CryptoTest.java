package cfucli.warren.wormhole.crypto;

import module java.base;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CryptoTest {
    static final HexFormat HEX = HexFormat.of();
    static final String APPID = "lothar.com/wormhole/text-or-file-xfer";

    @Test
    void hkdfRfc5869Case1() {
        var okm = Hkdf.sha256(HEX.parseHex("0b".repeat(22)), HEX.parseHex("000102030405060708090a0b0c"),
            HEX.parseHex("f0f1f2f3f4f5f6f7f8f9"), 42);
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", HEX.formatHex(okm));
    }

    @Test
    void spake2MatchesPythonVectors() {
        check("208-guitarist-revenge", "6485487357952699380016374735734548472177072072108719038839059370176415877568",
            "535ee9833f7279eef47b7e995294fa79602ceed04e2492101746c162b98e703324",
            "538c54f616367e705af5bb6f2f8ddf9890b4519c8fcb462c13bd45acf51e79c7f5",
            "ad2d9dc1ae62eabdc784a84f75abd1fcd598661763690f7cfa20bdb2651c04ef");
        check("315-guitarist-revenge", "927706291011165667635425598714659712457778887641391835826577945044718856476",
            "53c2b9a067e3f394e92b8712a1ac9d4ccdea39ec0451b8b7aea4a8ca442fc98900",
            "5318c176811ba455aee0bbf26549723750b50df3e851f3f78010a1a449bf286feb",
            "61e5392e02947f8247bacbf26a57af364b852f3e8c2669a7dce7e6674d684bdd");
    }

    static void check(String code, String scalar, String ours, String peer, String key) {
        var s = new Spake2(code, APPID, new BigInteger(scalar));
        assertEquals(ours, HEX.formatHex(s.start()));
        assertEquals(key, HEX.formatHex(s.finish(HEX.parseHex(peer))));
    }

    @Test
    void spake2BothSidesAgree() {
        var a = new Spake2("4-purple-sausages", APPID);
        var b = new Spake2("4-purple-sausages", APPID);
        var ma = a.start();
        var mb = b.start();
        assertArrayEquals(a.finish(mb), b.finish(ma));
        var c = new Spake2("4-purple-sausages", APPID);
        var d = new Spake2("4-purple-sausage", APPID);
        var mc = c.start();
        var md = d.start();
        assertFalse(Arrays.equals(c.finish(md), d.finish(mc)));
    }

    @Test
    void secretBoxRoundTripAndTamper() throws Exception {
        var box = new SecretBox(SecretBox.random(32));
        var msg = "hello wormhole".getBytes();
        var sealed = box.sealWithRandomNonce(msg);
        assertArrayEquals(msg, box.openWithNonce(sealed));
        sealed[sealed.length - 1] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> box.openWithNonce(sealed));
    }

    @Test
    void secretBoxNaclVector() throws Exception {
        var key = HEX.parseHex("1b27556473e985d462cd51197a9a46c76009549eac6474f206c4ee0844f68389");
        var nonce = HEX.parseHex("69696ee955b62b73cd62bda875fc73d68219e0036b7a0b37");
        var plain = new byte[131];
        var m = HEX.parseHex("be075fc53c81f2d5cf141316ebeb0c7b5228c52a4c62cbd44b66849b64244ffce5ecbaaf33bd751a1ac728d45e6c61296cdc3c01233561f41db66cce314adb310e3be8250c46f06dceea3a7fa1348057e2f6556ad6b1318a024a838f21af1fde048977eb48f59ffd4924ca1c60902e52f0a089bc76897040e082f937763848645e0705");
        System.arraycopy(m, 0, plain, 0, m.length);
        var sealed = new SecretBox(key).seal(nonce, plain, 0, plain.length);
        assertEquals("f3ffc7703f9400e52a7dfb4b3d3305d9", HEX.formatHex(Arrays.copyOf(sealed, 16)));
    }
}
