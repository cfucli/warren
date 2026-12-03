package cfucli.warren.wormhole.json;

import module java.base;

/** The small JSON subset the wormhole protocols use: objects, arrays, strings, numbers, booleans, null. */
public final class Json {
    private Json() {}

    public static Object parse(String text) { return new JsonParser(text).parseAll(); }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        if (parse(text) instanceof Map<?, ?> m) return (Map<String, Object>) m;
        throw new IllegalArgumentException("expected a JSON object");
    }

    public static Map<String, Object> obj(Object... kv) {
        var m = new LinkedHashMap<String, Object>();
        for (int k = 0; k < kv.length; k += 2) m.put((String) kv[k], kv[k + 1]);
        return m;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> sub(Map<String, Object> m, String key) {
        return m != null && m.get(key) instanceof Map<?, ?> v ? (Map<String, Object>) v : null;
    }

    public static List<?> list(Map<String, Object> m, String key) {
        return m != null && m.get(key) instanceof List<?> v ? v : List.of();
    }

    public static String str(Map<String, Object> m, String key) {
        return m != null && m.get(key) instanceof String v ? v : null;
    }

    public static long num(Map<String, Object> m, String key, long fallback) {
        return m != null && m.get(key) instanceof Number v ? v.longValue() : fallback;
    }

    public static String write(Object v) {
        var sb = new StringBuilder();
        write(sb, v);
        return sb.toString();
    }

    static void write(StringBuilder sb, Object v) {
        switch (v) {
            case null -> sb.append("null");
            case String str -> quote(sb, str);
            case Boolean b -> sb.append(b);
            case Number n -> sb.append(n);
            case Map<?, ?> m -> {
                sb.append('{');
                var first = true;
                for (var e : m.entrySet()) {
                    if (!first) sb.append(", ");
                    first = false;
                    quote(sb, String.valueOf(e.getKey()));
                    sb.append(": ");
                    write(sb, e.getValue());
                }
                sb.append('}');
            }
            case Collection<?> c -> {
                sb.append('[');
                var first = true;
                for (var e : c) {
                    if (!first) sb.append(", ");
                    first = false;
                    write(sb, e);
                }
                sb.append(']');
            }
            default -> throw new IllegalArgumentException("cannot write " + v.getClass());
        }
    }

    static void quote(StringBuilder sb, String str) {
        sb.append('"');
        for (var c : str.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append("\\u%04x".formatted((int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }
}
