package cfucli.warren.wormhole.json;

import module java.base;

/** The msgpack subset the dilated file-transfer messages need: maps, arrays, strings, integers, bytes, booleans, nil. */
public final class MsgPack {
    private MsgPack() {}

    public static byte[] write(Object v) {
        var out = new ByteArrayOutputStream();
        write(new DataOutputStream(out), v);
        return out.toByteArray();
    }

    static void write(DataOutputStream o, Object v) {
        try {
            switch (v) {
                case null -> o.write(0xc0);
                case Boolean b -> o.write(b ? 0xc3 : 0xc2);
                case Number n -> integer(o, n.longValue());
                case String s -> {
                    var b = s.getBytes(StandardCharsets.UTF_8);
                    if (b.length < 32) o.write(0xa0 | b.length);
                    else if (b.length < 256) { o.write(0xd9); o.write(b.length); }
                    else if (b.length < 65536) { o.write(0xda); o.writeShort(b.length); }
                    else { o.write(0xdb); o.writeInt(b.length); }
                    o.write(b);
                }
                case byte[] b -> {
                    if (b.length < 256) { o.write(0xc4); o.write(b.length); }
                    else if (b.length < 65536) { o.write(0xc5); o.writeShort(b.length); }
                    else { o.write(0xc6); o.writeInt(b.length); }
                    o.write(b);
                }
                case Map<?, ?> m -> {
                    header(o, m.size(), 0x80, 0xde, 0xdf);
                    for (var e : m.entrySet()) { write(o, String.valueOf(e.getKey())); write(o, e.getValue()); }
                }
                case Collection<?> c -> {
                    header(o, c.size(), 0x90, 0xdc, 0xdd);
                    for (var e : c) write(o, e);
                }
                default -> throw new IllegalArgumentException("cannot msgpack " + v.getClass());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void header(DataOutputStream o, int n, int fix, int b16, int b32) throws IOException {
        if (n < 16) o.write(fix | n);
        else if (n < 65536) { o.write(b16); o.writeShort(n); }
        else { o.write(b32); o.writeInt(n); }
    }

    static void integer(DataOutputStream o, long n) throws IOException {
        if (n >= 0 && n < 128) o.write((int) n);
        else if (n < 0 && n >= -32) o.write((int) n & 0xff);
        else if (n >= 0 && n <= 0xffffffffL) { o.write(0xce); o.writeInt((int) n); }
        else if (n >= Integer.MIN_VALUE && n < 0) { o.write(0xd2); o.writeInt((int) n); }
        else { o.write(n >= 0 ? 0xcf : 0xd3); o.writeLong(n); }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> readMap(byte[] b, int off) throws IOException {
        if (read(new DataInputStream(new ByteArrayInputStream(b, off, b.length - off))) instanceof Map<?, ?> m)
            return (Map<String, Object>) m;
        throw new IOException("expected a msgpack map");
    }

    static Object read(DataInputStream in) throws IOException {
        var t = in.readUnsignedByte();
        if (t <= 0x7f) return (long) t;
        if (t >= 0xe0) return (long) (byte) t;
        if ((t & 0xf0) == 0x80) return map(in, t & 0x0f);
        if ((t & 0xf0) == 0x90) return array(in, t & 0x0f);
        if ((t & 0xe0) == 0xa0) return str(in, t & 0x1f);
        return switch (t) {
            case 0xc0 -> null;
            case 0xc2 -> false;
            case 0xc3 -> true;
            case 0xc4 -> bytes(in, in.readUnsignedByte());
            case 0xc5 -> bytes(in, in.readUnsignedShort());
            case 0xc6 -> bytes(in, in.readInt());
            case 0xcc -> (long) in.readUnsignedByte();
            case 0xcd -> (long) in.readUnsignedShort();
            case 0xce -> Integer.toUnsignedLong(in.readInt());
            case 0xcf, 0xd3 -> in.readLong();
            case 0xd0 -> (long) in.readByte();
            case 0xd1 -> (long) in.readShort();
            case 0xd2 -> (long) in.readInt();
            case 0xd9 -> str(in, in.readUnsignedByte());
            case 0xda -> str(in, in.readUnsignedShort());
            case 0xdb -> str(in, in.readInt());
            case 0xdc -> array(in, in.readUnsignedShort());
            case 0xdd -> array(in, in.readInt());
            case 0xde -> map(in, in.readUnsignedShort());
            case 0xdf -> map(in, in.readInt());
            default -> throw new IOException("unsupported msgpack type 0x" + Integer.toHexString(t));
        };
    }

    static Map<String, Object> map(DataInputStream in, int n) throws IOException {
        var m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < n; i++) m.put(String.valueOf(read(in)), read(in));
        return m;
    }

    static List<Object> array(DataInputStream in, int n) throws IOException {
        var l = new ArrayList<Object>(n);
        for (int i = 0; i < n; i++) l.add(read(in));
        return l;
    }

    static String str(DataInputStream in, int n) throws IOException { return new String(bytes(in, n), StandardCharsets.UTF_8); }

    static byte[] bytes(DataInputStream in, int n) throws IOException {
        if (n < 0 || n > (16 << 20)) throw new IOException("msgpack item too large");
        var b = new byte[n];
        in.readFully(b);
        return b;
    }
}
