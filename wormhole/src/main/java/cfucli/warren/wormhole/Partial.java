package cfucli.warren.wormhole;

import module java.base;
import cfucli.warren.wormhole.json.Json;
import org.bouncycastle.crypto.digests.Blake2bDigest;

import static cfucli.warren.wormhole.json.Json.*;

/**
 * A partly received file kept for resuming: {@code ~warren~<name>.part} beside the destination (as Syncthing keeps
 * its temporary files), {@code ~warren~<name>.part.json} naming the source file (name, size, timestamp), and
 * {@code ~warren~<name>.part.hashes}, the SHA-256 of every completed 1 MiB chunk, appended as data is written.
 * On resume the part file is hashed again and every chunk from the start that still matches is trusted, as a
 * BitTorrent client rechecks its pieces: a killed process loses at most the chunk in progress, and a torn write
 * after a power cut shows up as a mismatch instead of passing as data.
 */
final class Partial implements Closeable {
    static final int CHUNK = 1 << 20, HASH = 32;

    final Path part, sidecar, hashes;
    final String filename;
    final long size, timestamp;
    final MessageDigest chunk = V2.sha256();
    long chunkFill;
    OutputStream hashLog;

    Partial(Path dir, String filename, long size, long timestamp) {
        this.part = dir.resolve("~warren~" + filename + ".part");
        this.sidecar = dir.resolve("~warren~" + filename + ".part.json");
        this.hashes = dir.resolve("~warren~" + filename + ".part.hashes");
        this.filename = filename;
        this.size = size;
        this.timestamp = timestamp;
    }

    /**
     * Bytes of an earlier attempt at the same file that still match their chunk hashes (a multiple of the chunk
     * size, or the whole file); the two digests are fed with exactly that prefix.
     */
    long resumable(Blake2bDigest b2, MessageDigest prefix) {
        try {
            if (!Files.exists(part) || !Files.exists(sidecar) || !Files.exists(hashes)) return 0;
            var m = Json.parseObject(Files.readString(sidecar));
            if (!filename.equals(str(m, "filename")) || num(m, "bytes", -1) != size || num(m, "timestamp", -1) != timestamp
                || num(m, "chunk", -1) != CHUNK) return 0;
            var known = Files.readAllBytes(hashes);
            var buf = new byte[CHUNK];
            long trusted = 0;
            try (var in = Files.newInputStream(part)) {
                for (int i = 0; (i + 1) * HASH <= known.length && trusted < size; i++) {
                    var n = in.readNBytes(buf, 0, (int) Math.min(CHUNK, size - trusted));
                    if (n < Math.min(CHUNK, size - trusted)) break;
                    var h = V2.sha256().digest(Arrays.copyOf(buf, n));
                    if (!Arrays.equals(h, 0, HASH, known, i * HASH, (i + 1) * HASH)) break;
                    b2.update(buf, 0, n);
                    prefix.update(buf, 0, n);
                    trusted += n;
                }
            }
            return trusted;
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    /** Opens the part file for writing from {@code offset} (a chunk boundary), discarding anything after it. */
    FileChannel open(long offset) throws IOException {
        Files.writeString(sidecar, Json.write(obj("filename", filename, "bytes", size, "timestamp", timestamp, "chunk", CHUNK)));
        var ch = FileChannel.open(part, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        ch.truncate(offset);
        ch.position(offset);
        try (var h = FileChannel.open(hashes, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            h.truncate(offset / CHUNK * HASH);
        }
        hashLog = new BufferedOutputStream(Files.newOutputStream(hashes, StandardOpenOption.APPEND), 4096);
        chunk.reset();
        chunkFill = 0;
        return ch;
    }

    /** Feeds bytes just written to the part file; each completed chunk's hash goes to the log at once. */
    void wrote(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            var n = (int) Math.min(len, CHUNK - chunkFill);
            chunk.update(b, off, n);
            chunkFill += n;
            off += n;
            len -= n;
            if (chunkFill == CHUNK) endChunk();
        }
    }

    void endChunk() throws IOException {
        hashLog.write(chunk.digest());
        hashLog.flush();
        chunkFill = 0;
    }

    /** At the end of the data: the last, shorter chunk gets its hash too. */
    void finish() throws IOException {
        if (chunkFill > 0) endChunk();
        close();
    }

    @Override
    public void close() throws IOException {
        if (hashLog != null) hashLog.close();
        hashLog = null;
    }

    Path complete(Path dir) throws IOException {
        close();
        var target = FileNames.unique(dir, filename);
        Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
        Files.deleteIfExists(sidecar);
        Files.deleteIfExists(hashes);
        return target;
    }

    void discard() {
        try {
            close();
            Files.deleteIfExists(part);
            Files.deleteIfExists(sidecar);
            Files.deleteIfExists(hashes);
        } catch (IOException ignored) {}
    }
}
