package cfucli.warren.wormhole.dilation;

import module java.base;
import org.bouncycastle.crypto.digests.Blake2sDigest;
import org.bouncycastle.crypto.macs.HMac;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.math.ec.rfc7748.X25519;

/** Noise_NNpsk0_25519_ChaChaPoly_BLAKE2s: Leader is the initiator ("psk, e"), Follower the responder ("e, ee"). */
public final class Noise {
    public static final int MAX_MESSAGE = 65535, TAG = 16, MAX_PAYLOAD = MAX_MESSAGE - TAG;
    static final byte[] NAME = "Noise_NNpsk0_25519_ChaChaPoly_BLAKE2s".getBytes(StandardCharsets.US_ASCII);

    final boolean initiator;
    final byte[] psk, ePriv = new byte[32], ePub = new byte[32];
    byte[] h, ck, k;
    long n;
    byte[] reRemote;
    NoiseCipher send, recv;

    public Noise(boolean initiator, byte[] psk, byte[] prologue, byte[] ephemeralPrivate) {
        this.initiator = initiator;
        this.psk = psk.clone();
        if (ephemeralPrivate != null) System.arraycopy(ephemeralPrivate, 0, ePriv, 0, 32);
        else X25519.generatePrivateKey(new SecureRandom(), ePriv);
        X25519.generatePublicKey(ePriv, 0, ePub, 0);
        h = NAME.length <= 32 ? Arrays.copyOf(NAME, 32) : hash(NAME);
        ck = h.clone();
        mixHash(prologue);
    }

    public Noise(boolean initiator, byte[] psk) { this(initiator, psk, new byte[0], null); }

    /** Initiator: message 1. Responder: message 2 (after reading message 1). */
    public byte[] writeHandshake(byte[] payload) throws GeneralSecurityException {
        var out = new ByteArrayOutputStream();
        if (initiator) mixKeyAndHash(psk);
        out.writeBytes(ePub);
        mixHash(ePub);
        mixKey(ePub);
        if (!initiator) mixKey(dh(reRemote));
        out.writeBytes(encryptAndHash(payload));
        if (!initiator) split();
        return out.toByteArray();
    }

    public byte[] readHandshake(byte[] message) throws GeneralSecurityException {
        if (message.length < 32 + TAG) throw new AEADBadTagException("handshake message too short");
        if (!initiator) mixKeyAndHash(psk);
        reRemote = Arrays.copyOf(message, 32);
        mixHash(reRemote);
        mixKey(reRemote);
        if (initiator) mixKey(dh(reRemote));
        var payload = decryptAndHash(Arrays.copyOfRange(message, 32, message.length));
        if (initiator) split();
        return payload;
    }

    public byte[] handshakeHash() { return h.clone(); }

    public byte[] encrypt(byte[] plain, int off, int len) throws GeneralSecurityException { return send.crypt(true, null, plain, off, len); }

    public byte[] decrypt(byte[] cipher, int off, int len) throws GeneralSecurityException { return recv.crypt(false, null, cipher, off, len); }

    byte[] dh(byte[] remote) throws GeneralSecurityException {
        var shared = new byte[32];
        if (!X25519.calculateAgreement(ePriv, 0, remote, 0, shared, 0)) throw new AEADBadTagException("bad X25519 point");
        return shared;
    }

    void mixHash(byte[] data) { h = hash(h, data); }

    void mixKey(byte[] ikm) {
        var out = hkdf(ck, ikm, 2);
        ck = out[0];
        k = out[1];
        n = 0;
    }

    void mixKeyAndHash(byte[] ikm) {
        var out = hkdf(ck, ikm, 3);
        ck = out[0];
        mixHash(out[1]);
        k = out[2];
        n = 0;
    }

    byte[] encryptAndHash(byte[] plain) throws GeneralSecurityException {
        var c = NoiseCipher.aead(true, k, n++, h, plain, 0, plain.length);
        mixHash(c);
        return c;
    }

    byte[] decryptAndHash(byte[] cipher) throws GeneralSecurityException {
        var p = NoiseCipher.aead(false, k, n++, h, cipher, 0, cipher.length);
        mixHash(cipher);
        return p;
    }

    void split() {
        var out = hkdf(ck, new byte[0], 2);
        var c1 = new NoiseCipher(out[0]);
        var c2 = new NoiseCipher(out[1]);
        send = initiator ? c1 : c2;
        recv = initiator ? c2 : c1;
    }

    static byte[] hash(byte[]... parts) {
        var d = new Blake2sDigest(256);
        for (var p : parts) d.update(p, 0, p.length);
        var out = new byte[32];
        d.doFinal(out, 0);
        return out;
    }

    static byte[] hmac(byte[] key, byte[]... parts) {
        var mac = new HMac(new Blake2sDigest(256));
        mac.init(new KeyParameter(key));
        for (var p : parts) mac.update(p, 0, p.length);
        var out = new byte[32];
        mac.doFinal(out, 0);
        return out;
    }

    static byte[][] hkdf(byte[] chainingKey, byte[] ikm, int outputs) {
        var temp = hmac(chainingKey, ikm);
        var out = new byte[outputs][];
        var prev = new byte[0];
        for (int i = 0; i < outputs; i++) {
            prev = hmac(temp, prev, new byte[]{(byte) (i + 1)});
            out[i] = prev;
        }
        return out;
    }
}
