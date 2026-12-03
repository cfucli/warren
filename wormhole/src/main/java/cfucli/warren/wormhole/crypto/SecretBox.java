package cfucli.warren.wormhole.crypto;

import module java.base;
import org.bouncycastle.crypto.engines.XSalsa20Engine;
import org.bouncycastle.crypto.macs.Poly1305;
import org.bouncycastle.crypto.params.*;

public final class SecretBox {
    public static final int NONCE = 24, TAG = 16, KEY = 32;
    static final SecureRandom RANDOM = new SecureRandom();

    final byte[] key;
    final XSalsa20Engine cipher = new XSalsa20Engine();
    final Poly1305 mac = new Poly1305();
    final byte[] polyKey = new byte[32];

    public SecretBox(byte[] key) {
        if (key.length != KEY) throw new IllegalArgumentException("key must be 32 bytes");
        this.key = key.clone();
    }

    public byte[] seal(byte[] nonce, byte[] plain, int off, int len) {
        var out = new byte[TAG + len];
        start(nonce);
        cipher.processBytes(plain, off, len, out, TAG);
        mac.update(out, TAG, len);
        mac.doFinal(out, 0);
        return out;
    }

    public byte[] open(byte[] nonce, byte[] boxed, int off, int len) throws GeneralSecurityException {
        if (len < TAG) throw new AEADBadTagException("record too short");
        start(nonce);
        mac.update(boxed, off + TAG, len - TAG);
        var tag = new byte[TAG];
        mac.doFinal(tag, 0);
        if (!MessageDigest.isEqual(tag, Arrays.copyOfRange(boxed, off, off + TAG)))
            throw new AEADBadTagException("decryption failed: wrong key or tampered data");
        var out = new byte[len - TAG];
        cipher.processBytes(boxed, off + TAG, out.length, out, 0);
        return out;
    }

    void start(byte[] nonce) {
        cipher.init(true, new ParametersWithIV(new KeyParameter(key), nonce));
        Arrays.fill(polyKey, (byte) 0);
        cipher.processBytes(polyKey, 0, 32, polyKey, 0);
        mac.init(new KeyParameter(polyKey));
    }

    public byte[] sealWithRandomNonce(byte[] plain) {
        var nonce = new byte[NONCE];
        RANDOM.nextBytes(nonce);
        var boxed = seal(nonce, plain, 0, plain.length);
        var out = new byte[NONCE + boxed.length];
        System.arraycopy(nonce, 0, out, 0, NONCE);
        System.arraycopy(boxed, 0, out, NONCE, boxed.length);
        return out;
    }

    public byte[] openWithNonce(byte[] nonceAndBox) throws GeneralSecurityException {
        if (nonceAndBox.length < NONCE + TAG) throw new AEADBadTagException("message too short");
        return open(Arrays.copyOf(nonceAndBox, NONCE), nonceAndBox, NONCE, nonceAndBox.length - NONCE);
    }

    public static byte[] random(int n) {
        var b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }
}
