package cfucli.warren.wormhole.dilation;

import module java.base;

/** One L3 record: KCM, PING, PONG, OPEN, DATA, CLOSE or ACK, encoded as Python's dilation "ged" does it. */
final class Rec {
    static final byte KCM = 0, PING = 1, PONG = 2, OPEN = 3, DATA = 4, CLOSE = 5, ACK = 6;

    final byte type;
    final int scid;
    final long seq;
    final byte[] body;

    Rec(byte type, int scid, long seq, byte[] body) {
        this.type = type;
        this.scid = scid;
        this.seq = seq;
        this.body = body;
    }

    static Rec kcm() { return new Rec(KCM, 0, 0, new byte[0]); }
    static Rec ping(byte[] id) { return new Rec(PING, 0, 0, id); }
    static Rec pong(byte[] id) { return new Rec(PONG, 0, 0, id); }
    static Rec ack(long seq) { return new Rec(ACK, 0, seq, new byte[0]); }
    static Rec open(int scid, long seq, String subprotocol) { return new Rec(OPEN, scid, seq, subprotocol.getBytes(StandardCharsets.UTF_8)); }
    static Rec data(int scid, long seq, byte[] data) { return new Rec(DATA, scid, seq, data); }
    static Rec close(int scid, long seq) { return new Rec(CLOSE, scid, seq, new byte[0]); }

    boolean sequenced() { return type == OPEN || type == DATA || type == CLOSE; }

    String subprotocol() { return new String(body, StandardCharsets.UTF_8); }

    byte[] encode() {
        return switch (type) {
            case KCM -> new byte[]{KCM};
            case PING, PONG -> ByteBuffer.allocate(5).put(type).put(body, 0, 4).array();
            case ACK -> ByteBuffer.allocate(5).put(type).putInt((int) seq).array();
            default -> ByteBuffer.allocate(9 + body.length).put(type).putInt(scid).putInt((int) seq).put(body).array();
        };
    }

    static Rec parse(byte[] b) throws IOException {
        if (b.length == 0) throw new IOException("empty dilation record");
        var bb = ByteBuffer.wrap(b);
        var type = bb.get();
        return switch (type) {
            case KCM -> kcm();
            case PING, PONG -> new Rec(type, 0, 0, Arrays.copyOfRange(b, 1, 5));
            case ACK -> ack(Integer.toUnsignedLong(bb.getInt()));
            case OPEN, DATA, CLOSE -> new Rec(type, bb.getInt(), Integer.toUnsignedLong(bb.getInt()), Arrays.copyOfRange(b, 9, b.length));
            default -> throw new IOException("unknown dilation record type " + type);
        };
    }

    @Override
    public String toString() { return "Rec(" + type + " scid=" + scid + " seq=" + seq + " " + body.length + "b)"; }
}
