package cfucli.warren.wormhole;

import module java.base;
import cfucli.warren.wormhole.dilation.*;
import org.bouncycastle.crypto.digests.Blake2bDigest;

import static cfucli.warren.wormhole.V2.*;
import static cfucli.warren.wormhole.json.Json.*;

/** The sending side of transfer-v2: offer, wait for the answer, resume where the receiver says, stream, compare hashes. */
final class DilatedSend {
    static final Duration ANSWER = Duration.ofMinutes(30), ACK_WAIT = Duration.ofMinutes(5);

    final Flow flow;
    final Path path;
    final boolean resume;

    DilatedSend(Flow flow, Path path, boolean resume) {
        this.flow = flow;
        this.path = path;
        this.resume = resume;
    }

    Result run() throws Exception {
        var d = flow.dilate();
        var sc = d.open(SUBPROTOCOL);
        var total = Files.isDirectory(path) ? directory(d, sc) : file(d, sc);
        sc.close();
        while (sc.read(Duration.ofSeconds(10)) != null) {}
        for (int i = 0; i < 100 && !d.flushed(); i++) Thread.sleep(100);
        flow.report(Stage.DONE, total, total, d.connection());
        return new Result().file(path.toString()).bytes(total).via(d.via()).attempts(d.attempts())
            .connection("dilated " + d.connection() + ", " + d.generations() + " connection(s)");
    }

    long file(Dilation d, Subchannel sc) throws Exception {
        var size = Files.size(path);
        send(sc, FILE_OFFER, offer(path));
        var answer = read(sc, ANSWER);
        if (answer[0] == REJECT) throw new WormholeException("the receiver declined: " + str(body(answer), "reason"));
        if (answer[0] != ACCEPT) throw new WormholeException("unexpected answer kind " + answer[0]);
        var accept = body(answer);
        var b2 = blake2b();
        long start = 0;
        var offset = num(accept, "offset", 0);
        if (resume && offset > 0 && offset <= size) {
            var sha = sha256();
            hashPrefix(path, offset, b2, sha);
            if (accept.get("prefix_sha256") instanceof byte[] theirs && MessageDigest.isEqual(theirs, sha.digest())) start = offset;
            else b2 = blake2b();
            send(sc, RESUME_FROM, obj("offset", start));
            flow.report(Stage.TRANSFERRING, start, size, start > 0 ? "resuming at " + start + " bytes" : "the receiver's partial file differs: from the start");
        }
        stream(d, sc, path, start, size, b2, 0, size);
        checkAck(sc, size, finish(b2));
        return size;
    }

    long directory(Dilation d, Subchannel sc) throws Exception {
        var files = new ArrayList<Path>();
        try (var walk = Files.walk(path)) {
            walk.filter(Files::isRegularFile).sorted().forEach(files::add);
        }
        long total = 0;
        var names = new ArrayList<Object>();
        for (var f : files) {
            total += Files.size(f);
            var parts = new ArrayList<Object>();
            path.relativize(f).forEach(p -> parts.add(p.toString()));
            names.add(parts);
        }
        send(sc, DIRECTORY_OFFER, obj("base", path.getFileName().toString(), "size", total, "files", names));
        var answer = read(sc, ANSWER);
        if (answer[0] != ACCEPT) throw new WormholeException("the receiver declined: " + str(body(answer), "reason"));
        long done = 0;
        var hashes = new ArrayList<byte[]>();
        for (var f : files) {
            var size = Files.size(f);
            send(sc, FILE_OFFER, offer(f));
            var b2 = blake2b();
            stream(d, sc, f, 0, size, b2, done, total);
            var hash = finish(b2);
            send(sc, ACK, obj("bytes", size, "hash", hash));
            hashes.add(hash);
            done += size;
        }
        for (var h : hashes) {
            var theirs = read(sc, ACK_WAIT);
            if (theirs[0] != ACK || !(body(theirs).get("hash") instanceof byte[] th) || !MessageDigest.isEqual(th, h))
                throw new WormholeException("a file of the directory arrived damaged");
        }
        return total;
    }

    static Map<String, Object> offer(Path f) throws IOException {
        return obj("filename", f.getFileName().toString(), "timestamp", Files.getLastModifiedTime(f).to(TimeUnit.SECONDS), "bytes", Files.size(f));
    }

    void stream(Dilation d, Subchannel sc, Path f, long start, long size, Blake2bDigest b2, long before, long total) throws IOException {
        var rec = new byte[DATA_PAYLOAD + 1];
        rec[0] = DATA;
        try (var ch = FileChannel.open(f, StandardOpenOption.READ)) {
            ch.position(start);
            for (long pos = start; pos < size; ) {
                var bb = ByteBuffer.wrap(rec, 1, (int) Math.min(DATA_PAYLOAD, size - pos));
                while (bb.hasRemaining()) if (ch.read(bb) < 0) throw new WormholeException(f + " shrank while it was being sent");
                var n = bb.position() - 1;
                b2.update(rec, 1, n);
                sc.write(rec, 0, n + 1);
                pos += n;
                flow.report(Stage.TRANSFERRING, before + pos, total, d.connection());
            }
        }
    }

    void checkAck(Subchannel sc, long size, byte[] hash) throws Exception {
        send(sc, ACK, obj("bytes", size, "hash", hash));
        flow.report(Stage.VERIFYING, size, size, null);
        var theirs = read(sc, ACK_WAIT);
        if (theirs[0] != ACK) throw new WormholeException("expected the receiver's acknowledgement, got kind " + theirs[0]);
        var b = body(theirs);
        if (num(b, "bytes", -1) != size || !(b.get("hash") instanceof byte[] th) || !MessageDigest.isEqual(th, hash))
            throw new WormholeException("the receiver's BLAKE2b differs from ours: the file arrived damaged");
    }
}
