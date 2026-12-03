package cfucli.warren.p2p;

import module java.base;

/** STUN binding requests (RFC 8489): what address and port a server sees our UDP socket as. */
public final class Stun {
    static final int MAGIC = 0x2112A442, BINDING = 0x0001, SUCCESS = 0x0101, MAPPED = 0x0001, XOR_MAPPED = 0x0020;

    private Stun() {}

    public static byte[] request(byte[] txid) {
        return ByteBuffer.allocate(20).putShort((short) BINDING).putShort((short) 0).putInt(MAGIC).put(txid).array();
    }

    public static byte[] newTransactionId() {
        var id = new byte[12];
        new SecureRandom().nextBytes(id);
        return id;
    }

    /** True for any STUN message (the magic cookie at byte 4, the top two bits clear), so it can be told apart from QUIC. */
    public static boolean isStun(byte[] buf, int off, int len) {
        return len >= 20 && (buf[off] & 0xc0) == 0 && ByteBuffer.wrap(buf, off + 4, 4).getInt() == MAGIC;
    }

    /** The mapped address in a binding success response for this transaction, or null if the packet is anything else. */
    public static InetSocketAddress parse(byte[] buf, int off, int len, byte[] txid) {
        if (!isStun(buf, off, len)) return null;
        var b = ByteBuffer.wrap(buf, off, len);
        if ((b.getShort() & 0xffff) != SUCCESS) return null;
        var bodyLen = b.getShort() & 0xffff;
        b.getInt();
        var id = new byte[12];
        b.get(id);
        if (!Arrays.equals(id, txid) || 20 + bodyLen > len) return null;
        InetSocketAddress plain = null;
        while (b.position() + 4 <= off + 20 + bodyLen) {
            var type = b.getShort() & 0xffff;
            var alen = b.getShort() & 0xffff;
            var value = new byte[alen];
            b.get(value);
            b.position(b.position() + (4 - alen % 4) % 4);
            if (type == XOR_MAPPED) return address(value, true, txid);
            if (type == MAPPED) plain = address(value, false, txid);
        }
        return plain;
    }

    static InetSocketAddress address(byte[] v, boolean xor, byte[] txid) {
        var family = v[1];
        var port = ((v[2] & 0xff) << 8 | (v[3] & 0xff)) ^ (xor ? MAGIC >>> 16 : 0);
        var addr = Arrays.copyOfRange(v, 4, family == 2 ? 20 : 8);
        if (xor) {
            var key = ByteBuffer.allocate(16).putInt(MAGIC).put(txid).array();
            for (int i = 0; i < addr.length; i++) addr[i] ^= key[i];
        }
        try {
            return new InetSocketAddress(InetAddress.getByAddress(addr), port);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** A binding success response, as a STUN server sends it (for the test server and for answering peers). */
    public static byte[] response(byte[] txid, InetSocketAddress seen) {
        var raw = seen.getAddress().getAddress();
        var key = ByteBuffer.allocate(16).putInt(MAGIC).put(txid).array();
        var x = raw.clone();
        for (int i = 0; i < x.length; i++) x[i] ^= key[i];
        var attrLen = 4 + x.length;
        return ByteBuffer.allocate(20 + 4 + attrLen).putShort((short) SUCCESS).putShort((short) (4 + attrLen)).putInt(MAGIC).put(txid)
            .putShort((short) XOR_MAPPED).putShort((short) attrLen).put((byte) 0).put((byte) (raw.length == 16 ? 2 : 1))
            .putShort((short) (seen.getPort() ^ (MAGIC >>> 16))).put(x).array();
    }

    /** The transaction id of a binding request, or null if the packet is not one. */
    public static byte[] bindingRequestId(byte[] buf, int off, int len) {
        if (!isStun(buf, off, len) || ((buf[off] & 0xff) << 8 | (buf[off + 1] & 0xff)) != BINDING) return null;
        return Arrays.copyOfRange(buf, off + 8, off + 20);
    }
}
