package cfucli.warren.wormhole.dilation;

import module java.base;
import javax.crypto.Cipher;
import javax.crypto.spec.*;

/** One direction's transport key with its counter nonce (ChaCha20-Poly1305, nonce = 4 zero bytes + 8-byte LE counter). */
final class NoiseCipher {
    final byte[] key;
    final Cipher cipher;
    long nonce;

    NoiseCipher(byte[] key) {
        this.key = key;
        try {
            cipher = Cipher.getInstance("ChaCha20-Poly1305");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    byte[] crypt(boolean encrypt, byte[] ad, byte[] in, int off, int len) throws GeneralSecurityException {
        return run(cipher, encrypt, key, nonce++, ad, in, off, len);
    }

    static byte[] aead(boolean encrypt, byte[] key, long n, byte[] ad, byte[] in, int off, int len) throws GeneralSecurityException {
        return run(Cipher.getInstance("ChaCha20-Poly1305"), encrypt, key, n, ad, in, off, len);
    }

    static byte[] run(Cipher c, boolean encrypt, byte[] key, long n, byte[] ad, byte[] in, int off, int len) throws GeneralSecurityException {
        var iv = new byte[12];
        for (int i = 0; i < 8; i++) iv[4 + i] = (byte) (n >>> (8 * i));
        c.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(key, "ChaCha20"), new IvParameterSpec(iv));
        if (ad != null) c.updateAAD(ad);
        return c.doFinal(in, off, len);
    }
}
