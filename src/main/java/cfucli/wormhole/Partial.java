package cfucli.wormhole;

import module java.base;
import cfucli.wormhole.json.Json;

import static cfucli.wormhole.json.Json.*;

/**
 * A partly received file kept for resuming, as Syncthing keeps its temporary files: {@code ~cfucli~<name>.part}
 * beside the destination, plus {@code ~cfucli~<name>.part.json} recording which source file it belongs to and how
 * many bytes are on disk for certain (written only after an fsync).
 */
final class Partial {
    static final long CHECKPOINT = 16L << 20;

    final Path part, sidecar;
    final String filename;
    final long size, timestamp;
    long verified;

    Partial(Path dir, String filename, long size, long timestamp) {
        this.part = dir.resolve("~cfucli~" + filename + ".part");
        this.sidecar = dir.resolve("~cfucli~" + filename + ".part.json");
        this.filename = filename;
        this.size = size;
        this.timestamp = timestamp;
    }

    /** Bytes already on disk from an earlier attempt at the same file (same name, size, timestamp), else 0. */
    long resumable() {
        try {
            if (!Files.exists(part) || !Files.exists(sidecar)) return 0;
            var m = Json.parseObject(Files.readString(sidecar));
            if (!filename.equals(str(m, "filename")) || num(m, "bytes", -1) != size || num(m, "timestamp", -1) != timestamp) return 0;
            var v = num(m, "verified", 0);
            return v > 0 && v <= size && Files.size(part) >= v ? v : 0;
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    /** Opens the part file for writing from {@code offset}, discarding anything after it. */
    FileChannel open(long offset) throws IOException {
        var ch = FileChannel.open(part, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        ch.truncate(offset);
        ch.position(offset);
        verified = offset;
        record();
        return ch;
    }

    /** After {@code ch.force}, records that everything up to the channel position is safely on disk. */
    void checkpoint(FileChannel ch) throws IOException {
        ch.force(false);
        verified = ch.position();
        record();
    }

    void record() throws IOException {
        var tmp = sidecar.resolveSibling(sidecar.getFileName() + ".tmp");
        Files.writeString(tmp, Json.write(obj("filename", filename, "bytes", size, "timestamp", timestamp, "verified", verified)));
        Files.move(tmp, sidecar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    Path complete(Path dir) throws IOException {
        var target = FileNames.unique(dir, filename);
        Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
        Files.deleteIfExists(sidecar);
        return target;
    }

    void discard() {
        try {
            Files.deleteIfExists(part);
            Files.deleteIfExists(sidecar);
        } catch (IOException ignored) {}
    }
}
