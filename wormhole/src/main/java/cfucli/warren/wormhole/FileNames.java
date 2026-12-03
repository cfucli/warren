package cfucli.warren.wormhole;

import module java.base;

/** Turns a name chosen by the peer into a safe single file name, and avoids overwriting anything. */
final class FileNames {
    static final Set<String> RESERVED = Set.of("con", "prn", "aux", "nul", "com1", "com2", "com3", "com4", "com5",
        "com6", "com7", "com8", "com9", "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");

    private FileNames() {}

    static String safe(String offered) {
        var name = offered == null ? "" : offered;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[\\x00-\\x1f<>:\"|?*]", "_").strip().replaceAll("[. ]+$", "");
        if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "received";
        var stem = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
        if (RESERVED.contains(stem.toLowerCase(Locale.ROOT))) name = "_" + name;
        return name;
    }

    static Path unique(Path dir, String name) {
        var p = dir.resolve(name);
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return p;
        var dot = name.lastIndexOf('.');
        var stem = dot > 0 ? name.substring(0, dot) : name;
        var ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            p = dir.resolve(stem + " (" + i + ")" + ext);
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return p;
        }
    }
}
