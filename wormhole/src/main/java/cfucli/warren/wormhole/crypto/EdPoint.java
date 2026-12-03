package cfucli.warren.wormhole.crypto;

import module java.base;

import static java.math.BigInteger.*;

/** Ed25519 group element in extended coordinates, arithmetic as python-spake2 does it (not constant time). */
public final class EdPoint {
    public static final BigInteger
        Q = TWO.pow(255).subtract(valueOf(19)),
        L = TWO.pow(252).add(new BigInteger("27742317777372353535851937790883648493")),
        D = valueOf(-121665).multiply(inv(valueOf(121666))).mod(Q),
        D2 = D.add(D).mod(Q),
        I = TWO.modPow(Q.subtract(ONE).shiftRight(2), Q);
    public static final EdPoint
        ZERO = new EdPoint(BigInteger.ZERO, ONE, ONE, BigInteger.ZERO),
        BASE = affine(xrecover(valueOf(4).multiply(inv(valueOf(5))).mod(Q)), valueOf(4).multiply(inv(valueOf(5))).mod(Q));

    final BigInteger x, y, z, t;

    EdPoint(BigInteger x, BigInteger y, BigInteger z, BigInteger t) {
        this.x = x; this.y = y; this.z = z; this.t = t;
    }

    static BigInteger inv(BigInteger v) { return v.modPow(Q.subtract(TWO), Q); }

    static EdPoint affine(BigInteger x, BigInteger y) {
        return new EdPoint(x.mod(Q), y.mod(Q), ONE, x.multiply(y).mod(Q));
    }

    static BigInteger xrecover(BigInteger y) {
        var yy = y.multiply(y);
        var xx = yy.subtract(ONE).multiply(inv(D.multiply(yy).add(ONE))).mod(Q);
        var x = xx.modPow(Q.add(valueOf(3)).shiftRight(3), Q);
        if (!x.multiply(x).subtract(xx).mod(Q).equals(BigInteger.ZERO)) x = x.multiply(I).mod(Q);
        if (x.testBit(0)) x = Q.subtract(x);
        return x;
    }

    static boolean onCurve(BigInteger x, BigInteger y) {
        var xx = x.multiply(x);
        var yy = y.multiply(y);
        return xx.negate().add(yy).subtract(ONE).subtract(D.multiply(xx).multiply(yy)).mod(Q).equals(BigInteger.ZERO);
    }

    public EdPoint add(EdPoint o) {
        var a = y.subtract(x).multiply(o.y.subtract(o.x)).mod(Q);
        var b = y.add(x).multiply(o.y.add(o.x)).mod(Q);
        var c = t.multiply(D2).multiply(o.t).mod(Q);
        var d = z.multiply(TWO).multiply(o.z).mod(Q);
        var e = b.subtract(a);
        var f = d.subtract(c);
        var g = d.add(c);
        var h = b.add(a);
        return new EdPoint(e.multiply(f).mod(Q), g.multiply(h).mod(Q), f.multiply(g).mod(Q), e.multiply(h).mod(Q));
    }

    public EdPoint mul(BigInteger n) {
        if (n.signum() < 0) throw new IllegalArgumentException("negative scalar");
        var r = ZERO;
        for (int i = n.bitLength() - 1; i >= 0; i--) {
            r = r.add(r);
            if (n.testBit(i)) r = r.add(this);
        }
        return r;
    }

    public boolean isZero() {
        var yy = y.mod(Q);
        return x.mod(Q).signum() == 0 && yy.equals(z.mod(Q)) && yy.signum() != 0;
    }

    public byte[] encode() {
        var zi = inv(z);
        var ax = x.multiply(zi).mod(Q);
        var ay = y.multiply(zi).mod(Q);
        var v = ax.testBit(0) ? ay.setBit(255) : ay;
        return littleEndian32(v);
    }

    public static EdPoint decode(byte[] s) {
        if (s.length != 32) throw new IllegalArgumentException("element must be 32 bytes");
        var raw = fromLittleEndian(s);
        var y = raw.clearBit(255);
        var x = xrecover(y);
        if (x.testBit(0) != raw.testBit(255)) x = Q.subtract(x);
        if (!onCurve(x, y)) throw new IllegalArgumentException("point is not on the curve");
        return affine(x, y);
    }

    public static EdPoint decodeSubgroupElement(byte[] s) {
        if (Arrays.equals(s, ZERO.encode())) throw new IllegalArgumentException("element was zero");
        var p = decode(s);
        if (!p.mul(L).isZero()) throw new IllegalArgumentException("element is not in the right group");
        return p;
    }

    public static EdPoint arbitraryElement(byte[] seed) {
        var h = Hkdf.sha256(seed, null, Hkdf.utf8("SPAKE2 arbitrary element"), 48);
        var y = new BigInteger(1, h).mod(Q);
        for (int plus = 0; ; plus++) {
            var yp = y.add(valueOf(plus)).mod(Q);
            var x = xrecover(yp);
            if (!onCurve(x, yp)) continue;
            var p8 = affine(x, yp).mul(valueOf(8));
            if (p8.isZero()) continue;
            return p8;
        }
    }

    static byte[] littleEndian32(BigInteger v) {
        var be = v.toByteArray();
        var out = new byte[32];
        for (int i = 0; i < 32 && i < be.length; i++) out[i] = be[be.length - 1 - i];
        return out;
    }

    static BigInteger fromLittleEndian(byte[] s) {
        var be = new byte[s.length];
        for (int i = 0; i < s.length; i++) be[i] = s[s.length - 1 - i];
        return new BigInteger(1, be);
    }
}
