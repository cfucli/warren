package cfucli.warren.wormhole.crypto;

import module java.base;

/** SPAKE2_Symmetric of python-spake2 0.9 on the Ed25519 group: the PAKE magic-wormhole uses. */
public final class Spake2 {
    static final byte SIDE = 'S';
    static final EdPoint S = EdPoint.arbitraryElement(Hkdf.utf8("symmetric"));

    final byte[] password, idSymmetric;
    final BigInteger pw, xy;
    byte[] outbound;

    public Spake2(String password, String idSymmetric) {
        this(password, idSymmetric, new BigInteger(1, SecretBox.random(64)).mod(EdPoint.L));
    }

    Spake2(String password, String idSymmetric, BigInteger xy) {
        this.password = Hkdf.utf8(password);
        this.idSymmetric = Hkdf.utf8(idSymmetric);
        this.pw = new BigInteger(1, Hkdf.sha256(this.password, null, Hkdf.utf8("SPAKE2 pw"), 48)).mod(EdPoint.L);
        this.xy = xy;
    }

    public byte[] start() {
        outbound = EdPoint.BASE.mul(xy).add(S.mul(pw)).encode();
        var msg = new byte[33];
        msg[0] = SIDE;
        System.arraycopy(outbound, 0, msg, 1, 32);
        return msg;
    }

    public byte[] finish(byte[] inboundSideAndMessage) {
        if (inboundSideAndMessage.length != 33 || inboundSideAndMessage[0] != SIDE)
            throw new IllegalArgumentException("peer is not a symmetric SPAKE2 side");
        var inbound = Arrays.copyOfRange(inboundSideAndMessage, 1, 33);
        var elem = EdPoint.decodeSubgroupElement(inbound);
        if (Arrays.equals(elem.encode(), outbound)) throw new IllegalArgumentException("reflected PAKE message");
        var unblind = S.mul(EdPoint.L.subtract(pw).mod(EdPoint.L));
        var k = elem.add(unblind).mul(xy.mod(EdPoint.L));
        var first = Arrays.compareUnsigned(inbound, outbound) <= 0 ? inbound : outbound;
        var second = first == inbound ? outbound : inbound;
        return Hkdf.sha256(Hkdf.sha256(password), Hkdf.sha256(idSymmetric), first, second, k.encode());
    }
}
