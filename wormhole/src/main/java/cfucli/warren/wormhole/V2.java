package cfucli.warren.wormhole;

import module java.base;
import cfucli.warren.wormhole.dilation.Subchannel;
import cfucli.warren.wormhole.json.MsgPack;
import org.bouncycastle.crypto.digests.Blake2bDigest;

import static cfucli.warren.wormhole.json.Json.*;

/**
 * Dilated file transfer ("transfer-v2", the draft in magic-wormhole-protocols PR 23): one subchannel per offer,
 * records of a kind byte plus msgpack. Kind 7 (ResumeFrom) belongs to our "resume-v1" feature.
 */
final class V2 {
    static final String SUBPROTOCOL = "transfer-v2", RESUME = "resume-v1";
    static final byte FILE_OFFER = 1, DIRECTORY_OFFER = 2, ACCEPT = 3, REJECT = 4, DATA = 5, ACK = 6, RESUME_FROM = 7;
    static final int DATA_PAYLOAD = 65509;

    private V2() {}

    static Map<String, Object> versions(String mode) {
        return obj(SUBPROTOCOL, obj("mode", mode, "features", obj(RESUME, obj())));
    }

    static boolean offered(Map<String, Object> peerVersions) {
        return sub(sub(peerVersions, "app_versions"), SUBPROTOCOL) != null;
    }

    static boolean resumable(Map<String, Object> peerVersions) {
        return sub(sub(sub(sub(peerVersions, "app_versions"), SUBPROTOCOL), "features"), RESUME) != null;
    }

    static void send(Subchannel sc, byte kind, Map<String, Object> message) throws IOException {
        var body = MsgPack.write(message);
        var rec = new byte[body.length + 1];
        rec[0] = kind;
        System.arraycopy(body, 0, rec, 1, body.length);
        sc.write(rec);
    }

    static byte[] read(Subchannel sc, Duration timeout) throws IOException, InterruptedException {
        var rec = sc.read(timeout);
        if (rec == null) throw new WormholeException(sc.isOpen() ? "the peer went quiet" : "the peer closed the transfer");
        if (rec.length == 0) throw new WormholeException("empty transfer record");
        return rec;
    }

    static Map<String, Object> body(byte[] rec) throws IOException { return MsgPack.readMap(rec, 1); }

    static Blake2bDigest blake2b() { return new Blake2bDigest(256); }

    static byte[] finish(Blake2bDigest d) {
        var out = new byte[32];
        d.doFinal(out, 0);
        return out;
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Hashes the first {@code length} bytes of a file into both digests. */
    static void hashPrefix(Path file, long length, Blake2bDigest b2, MessageDigest sha) throws IOException {
        var buf = new byte[1 << 20];
        try (var in = Files.newInputStream(file)) {
            for (long left = length; left > 0; ) {
                var n = in.readNBytes(buf, 0, (int) Math.min(buf.length, left));
                if (n <= 0) throw new EOFException(file + " is shorter than " + length + " bytes");
                b2.update(buf, 0, n);
                if (sha != null) sha.update(buf, 0, n);
                left -= n;
            }
        }
    }
}
