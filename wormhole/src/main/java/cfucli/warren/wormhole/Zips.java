package cfucli.warren.wormhole;

import module java.base;

import static cfucli.warren.wormhole.json.Json.*;

/** Directory mode ({@code zipfile/deflated}): zip to a temporary file to send, unzip safely on receipt. */
final class Zips {
    private Zips() {}

    static Path zipToTemp(Path dir) throws IOException {
        var zip = Files.createTempFile("wormhole-", ".zip");
        try (var out = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(zip), 1 << 16));
             var files = Files.walk(dir)) {
            for (var p : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                var entry = new ZipEntry(dir.relativize(p).toString().replace('\\', '/'));
                entry.setTime(Files.getLastModifiedTime(p).toMillis());
                out.putNextEntry(entry);
                Files.copy(p, out);
                out.closeEntry();
            }
        } catch (IOException e) {
            Files.deleteIfExists(zip);
            throw e;
        }
        return zip;
    }

    static Map<String, Object> offer(Path dir, Path zip) throws IOException {
        long bytes = 0, count = 0;
        try (var files = Files.walk(dir)) {
            for (var p : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                bytes += Files.size(p);
                count++;
            }
        }
        return obj("directory", obj("mode", "zipfile/deflated", "dirname", dir.getFileName().toString(),
            "zipsize", Files.size(zip), "numbytes", bytes, "numfiles", count));
    }

    static void unzip(Path zip, Path target) throws IOException {
        Files.createDirectories(target);
        var root = target.toAbsolutePath().normalize();
        try (var zf = new ZipFile(zip.toFile())) {
            for (var e : Collections.list(zf.entries())) {
                var dest = root.resolve(e.getName()).normalize();
                if (!dest.startsWith(root) || dest.equals(root)) throw new WormholeException("unsafe path in the received zip: " + e.getName());
                if (e.isDirectory()) { Files.createDirectories(dest); continue; }
                Files.createDirectories(dest.getParent());
                try (var in = zf.getInputStream(e)) {
                    Files.copy(in, dest);
                }
            }
        }
    }
}
