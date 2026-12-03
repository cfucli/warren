package cfucli.wormhole;

import module java.base;
import cfucli.wormhole.dilation.*;
import org.bouncycastle.crypto.digests.Blake2bDigest;

import static cfucli.wormhole.V2.*;
import static cfucli.wormhole.json.Json.*;

/**
 * The receiving side of transfer-v2. A single file goes to a resumable partial file: if an earlier attempt left
 * one for the same file, we answer with its verified length and the SHA-256 of that prefix, and the sender
 * continues from there when its own prefix matches.
 */
final class DilatedReceive {
    static final Duration WAIT = Duration.ofMinutes(10);

    final Flow flow;
    final Path dir;
    final boolean resume;

    DilatedReceive(Flow flow, Path dir, boolean resume) {
        this.flow = flow;
        this.dir = dir;
        this.resume = resume;
    }

    Result run() throws Exception {
        Files.createDirectories(dir);
        var d = flow.dilate();
        var sc = d.accept(SUBPROTOCOL, WAIT);
        if (sc == null) throw new WormholeException("the sender did not open a transfer");
        var first = read(sc, WAIT);
        Result r = switch (first[0]) {
            case FILE_OFFER -> file(d, sc, body(first));
            case DIRECTORY_OFFER -> directory(d, sc, body(first));
            default -> throw new WormholeException("unexpected offer kind " + first[0]);
        };
        while (sc.read(Duration.ofSeconds(30)) != null) {}
        sc.close();
        for (int i = 0; i < 100 && !d.flushed(); i++) Thread.sleep(100);
        return r.connection("dilated " + d.connection() + ", " + d.generations() + " connection(s)");
    }

    Result file(Dilation d, Subchannel sc, Map<String, Object> offer) throws Exception {
        var name = FileNames.safe(str(offer, "filename"));
        var size = num(offer, "bytes", -1);
        if (size < 0) return refuse(sc, "offer without a size");
        var p = new Partial(dir, name, size, num(offer, "timestamp", 0));
        var offset = resume ? p.resumable() : 0;
        if (dir.toFile().getUsableSpace() < size - offset) return refuse(sc, "not enough free disk space for " + size + " bytes");
        var b2 = blake2b();
        long start = 0;
        if (offset > 0) {
            var sha = sha256();
            hashPrefix(p.part, offset, b2, sha);
            send(sc, ACCEPT, obj("offset", offset, "prefix_sha256", sha.digest()));
            var from = read(sc, WAIT);
            if (from[0] != RESUME_FROM) throw new WormholeException("expected where to resume from, got kind " + from[0]);
            start = num(body(from), "offset", 0) == offset ? offset : 0;
            if (start == 0) b2 = blake2b();
        } else send(sc, ACCEPT, obj());
        flow.report(Stage.TRANSFERRING, start, size, start > 0 ? "resuming at " + start + " bytes, via " + d.connection() : d.connection());
        try (var ch = p.open(start)) {
            receive(d, sc, ch, start, size, b2, p, 0, size);
            p.checkpoint(ch);
        }
        verify(sc, size, finish(b2), p::discard);
        var target = p.complete(dir);
        flow.report(Stage.DONE, size, size, d.connection());
        return new Result().file(target.toString()).bytes(size);
    }

    Result directory(Dilation d, Subchannel sc, Map<String, Object> offer) throws Exception {
        var total = num(offer, "size", -1);
        if (dir.toFile().getUsableSpace() < total) return refuse(sc, "not enough free disk space for " + total + " bytes");
        var root = FileNames.unique(dir, FileNames.safe(str(offer, "base"))).toAbsolutePath().normalize();
        Files.createDirectories(root);
        send(sc, ACCEPT, obj());
        long done = 0;
        for (var entry : list(offer, "files")) {
            var target = root;
            for (var part : (List<?>) entry) target = target.resolve(FileNames.safe(String.valueOf(part)));
            if (!target.normalize().startsWith(root)) throw new WormholeException("unsafe path in the directory offer: " + entry);
            var header = read(sc, WAIT);
            if (header[0] != FILE_OFFER) throw new WormholeException("expected a file header, got kind " + header[0]);
            var size = num(body(header), "bytes", -1);
            Files.createDirectories(target.getParent());
            var b2 = blake2b();
            try (var ch = FileChannel.open(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                receive(d, sc, ch, 0, size, b2, null, done, total);
            }
            verify(sc, size, finish(b2), () -> {});
            done += size;
        }
        flow.report(Stage.DONE, done, total, d.connection());
        return new Result().file(root.toString()).bytes(done);
    }

    void receive(Dilation d, Subchannel sc, FileChannel ch, long start, long size, Blake2bDigest b2, Partial p, long before, long total)
            throws Exception {
        long sinceCheckpoint = 0;
        for (long pos = start; pos < size; ) {
            var rec = read(sc, WAIT);
            if (rec[0] != DATA) throw new WormholeException("expected file data, got kind " + rec[0]);
            var n = rec.length - 1;
            if (pos + n > size) throw new WormholeException("the sender sent more than the " + size + " bytes it offered");
            var bb = ByteBuffer.wrap(rec, 1, n);
            while (bb.hasRemaining()) ch.write(bb);
            b2.update(rec, 1, n);
            pos += n;
            sinceCheckpoint += n;
            if (p != null && sinceCheckpoint >= Partial.CHECKPOINT) {
                p.checkpoint(ch);
                sinceCheckpoint = 0;
            }
            flow.report(Stage.TRANSFERRING, before + pos, total, d.connection());
        }
    }

    /** The sender's FileAcknowledge first, then ours (as the draft orders it); a mismatch discards the data. */
    void verify(Subchannel sc, long size, byte[] ours, Runnable onMismatch) throws Exception {
        var theirs = read(sc, WAIT);
        if (theirs[0] != ACK) throw new WormholeException("expected the sender's acknowledgement, got kind " + theirs[0]);
        send(sc, ACK, obj("bytes", size, "hash", ours));
        var b = body(theirs);
        if (num(b, "bytes", -1) != size || !(b.get("hash") instanceof byte[] h) || !MessageDigest.isEqual(h, ours)) {
            onMismatch.run();
            throw new WormholeException("the received data does not match the sender's BLAKE2b");
        }
    }

    static Result refuse(Subchannel sc, String why) throws IOException {
        send(sc, REJECT, obj("reason", why));
        sc.close();
        throw new WormholeException("refused the offer: " + why);
    }
}
