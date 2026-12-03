package cfucli.warren.wormhole.session;

import module java.base;
import cfucli.warren.wormhole.WormholeException;
import cfucli.warren.wormhole.crypto.SecretBox;

/** Wormhole codes: nameplate plus PGP words, odd list first, alternating, as the Python client makes them. */
public final class Codes {
    static final String[] EVEN = new String[256], ODD = new String[256];

    static {
        try (var in = Codes.class.getResourceAsStream("/cfucli/warren/wormhole/pgp-words.txt")) {
            var lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            for (var line : lines) {
                var p = line.trim().split(" ");
                var b = Integer.parseInt(p[0], 16);
                EVEN[b] = p[1];
                ODD[b] = p[2];
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Codes() {}

    public static String words(int count) {
        var bytes = SecretBox.random(count);
        var out = new StringJoiner("-");
        for (int i = 0; i < count; i++) out.add((i % 2 == 0 ? ODD : EVEN)[bytes[i] & 0xff]);
        return out.toString();
    }

    public static String nameplate(String code) throws WormholeException {
        var dash = code.indexOf('-');
        var np = dash < 0 ? code : code.substring(0, dash);
        if (np.isEmpty() || !np.chars().allMatch(Character::isDigit) || dash < 0 || dash == code.length() - 1)
            throw new WormholeException("not a wormhole code: '" + code + "' (expected something like 7-crossover-clockwork)");
        return np;
    }
}
