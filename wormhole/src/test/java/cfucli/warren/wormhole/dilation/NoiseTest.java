package cfucli.warren.wormhole.dilation;

import module java.base;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The Noise_NNpsk0_25519_ChaChaPoly_BLAKE2s vector from cacophony (vectors/cacophony.txt). */
class NoiseTest {
    static final HexFormat HEX = HexFormat.of();
    static final byte[] PROLOGUE = HEX.parseHex("4a6f686e2047616c74"),
        PSK = HEX.parseHex("54686973206973206d7920417573747269616e20706572737065637469766521"),
        INIT_E = HEX.parseHex("893e28b9dc6ca8d611ab664754b8ceb7bac5117349a4439a6b0569da977c464a"),
        RESP_E = HEX.parseHex("bbdb4cdbd309f1a1f2e1456967fe288cadd6f712d65dc7b7793d5e63da6b375b");

    @Test
    void cacophonyVector() throws Exception {
        var init = new Noise(true, PSK, PROLOGUE, INIT_E);
        var resp = new Noise(false, PSK, PROLOGUE, RESP_E);
        var m1 = init.writeHandshake(HEX.parseHex("4c756477696720766f6e204d69736573"));
        assertEquals("ca35def5ae56cec33dc2036731ab14896bc4c75dbb07a61f879f8e3afa4c7944fda936bec35a8adfdff198386f7d5475880897edaaf7495314c99095a2e4d66a", HEX.formatHex(m1));
        assertEquals("4c756477696720766f6e204d69736573", HEX.formatHex(resp.readHandshake(m1)));
        var m2 = resp.writeHandshake(HEX.parseHex("4d757272617920526f746862617264"));
        assertEquals("95ebc60d2b1fa672c1f46a8aa265ef51bfe38e7ccb39ec5be34069f1448088434cd2a371993ba41ea11448024fca32766b169183c9e691a7a433279da7e729", HEX.formatHex(m2));
        assertEquals("4d757272617920526f746862617264", HEX.formatHex(init.readHandshake(m2)));
        assertEquals("b3e9c846d264120a4211e18307da91157a21e92e69b639c50f027f101db3e1a6", HEX.formatHex(init.handshakeHash()));
        var p3 = HEX.parseHex("462e20412e20486179656b");
        var c3 = init.encrypt(p3, 0, p3.length);
        assertEquals("bc44da303ae0beb08075fc4eb4e58235c67c2d1f53a4f2fff0bca7", HEX.formatHex(c3));
        assertArrayEquals(p3, resp.decrypt(c3, 0, c3.length));
        var p4 = HEX.parseHex("4361726c204d656e676572");
        var c4 = resp.encrypt(p4, 0, p4.length);
        assertEquals("416d1af83e9fa6966ce4e871156b131aa9bd7e9a1d6f8794f4872a", HEX.formatHex(c4));
        assertArrayEquals(p4, init.decrypt(c4, 0, c4.length));
    }

    @Test
    void wrongPskFails() throws Exception {
        var init = new Noise(true, PSK);
        var resp = new Noise(false, new byte[32]);
        assertThrows(GeneralSecurityException.class, () -> resp.readHandshake(init.writeHandshake(new byte[0])));
    }
}
