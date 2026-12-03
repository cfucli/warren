package cfucli.warren.p2p;

import module java.base;
import java.security.Signature;
import java.security.cert.X509Certificate;

/**
 * A throwaway self-signed EC P-256 certificate for the QUIC server, made at runtime. The peer is authenticated by the
 * layer inside the QUIC stream (dilation's Noise handshake), so nothing checks this certificate.
 */
public final class SelfSigned {
    public static final String ALIAS = "warren";
    public static final char[] PASSWORD = "warren".toCharArray();
    static final byte[] ECDSA_SHA256 = {0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 0x04, 0x03, 0x02},
        COMMON_NAME = {0x55, 0x04, 0x03};

    private SelfSigned() {}

    public static KeyStore keyStore() throws GeneralSecurityException, IOException {
        var gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        var keys = gen.generateKeyPair();
        var cert = certificate(keys);
        var ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry(ALIAS, keys.getPrivate(), PASSWORD, new java.security.cert.Certificate[]{cert});
        return ks;
    }

    static X509Certificate certificate(KeyPair keys) throws GeneralSecurityException {
        var algorithm = der(0x30, der(0x06, ECDSA_SHA256));
        var name = der(0x30, der(0x31, der(0x30, der(0x06, COMMON_NAME), der(0x0c, "warren".getBytes(StandardCharsets.UTF_8)))));
        var now = Instant.now();
        var validity = der(0x30, time(now.minus(Duration.ofDays(1))), time(now.plus(Duration.ofDays(365))));
        var serial = new byte[16];
        new SecureRandom().nextBytes(serial);
        serial[0] &= 0x7f;
        var tbs = der(0x30, der(0xa0, der(0x02, new byte[]{2})), der(0x02, serial), algorithm, name, validity, name,
            keys.getPublic().getEncoded());
        var signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(keys.getPrivate());
        signer.update(tbs);
        var signature = concat(new byte[]{0}, signer.sign());
        var cert = der(0x30, tbs, algorithm, der(0x03, signature));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(cert));
    }

    static byte[] time(Instant t) {
        var s = DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").withZone(ZoneOffset.UTC).format(t);
        return der(0x17, s.getBytes(StandardCharsets.US_ASCII));
    }

    static byte[] der(int tag, byte[]... parts) {
        var body = concat(parts);
        var n = body.length;
        var len = n < 128 ? new byte[]{(byte) n} : n < 256 ? new byte[]{(byte) 0x81, (byte) n} : new byte[]{(byte) 0x82, (byte) (n >> 8), (byte) n};
        return concat(new byte[]{(byte) tag}, len, body);
    }

    static byte[] concat(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (var p : parts) out.writeBytes(p);
        return out.toByteArray();
    }
}
