package cfucli.wormhole.transit;

import module java.base;

public record HostPort(String host, int port) {
    /** Parses {@code tcp:host:port}, {@code tcp://host:port} or {@code host:port}. */
    public static HostPort parse(String s) {
        var t = s.replaceFirst("^tcp:(//)?", "");
        var colon = t.lastIndexOf(':');
        if (colon < 0) throw new IllegalArgumentException("expected host:port, got " + s);
        return new HostPort(t.substring(0, colon).replaceAll("^\\[|]$", ""), Integer.parseInt(t.substring(colon + 1)));
    }

    @Override
    public String toString() { return (host.contains(":") ? "[" + host + "]" : host) + ":" + port; }
}
