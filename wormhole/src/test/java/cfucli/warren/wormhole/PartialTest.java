package cfucli.warren.wormhole;

import module java.base;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PartialTest {
    @Test
    void resumesFromTheLastIntactChunk() throws Exception {
        var dir = Files.createTempDirectory("partial");
        var data = new byte[5 * Partial.CHUNK + 1234];
        new Random(7).nextBytes(data);
        var p = new Partial(dir, "f.bin", data.length, 42);
        try (p; var ch = p.open(0)) {
            ch.write(ByteBuffer.wrap(data, 0, 3 * Partial.CHUNK + 100));
            p.wrote(data, 0, 3 * Partial.CHUNK + 100);
        }
        var again = new Partial(dir, "f.bin", data.length, 42);
        var b2 = V2.blake2b();
        var sha = V2.sha256();
        assertEquals(3L * Partial.CHUNK, again.resumable(b2, sha), "three whole chunks, the unfinished fourth is not trusted");
        assertArrayEquals(V2.sha256().digest(Arrays.copyOf(data, 3 * Partial.CHUNK)), sha.digest());

        try (var raf = new RandomAccessFile(again.part.toFile(), "rw")) {
            raf.seek(Partial.CHUNK + 10);
            raf.write(0x55 ^ data[Partial.CHUNK + 10]);
        }
        assertEquals(Partial.CHUNK, new Partial(dir, "f.bin", data.length, 42).resumable(V2.blake2b(), V2.sha256()), "a torn chunk stops the trust");
        assertEquals(0, new Partial(dir, "f.bin", data.length, 43).resumable(V2.blake2b(), V2.sha256()), "another timestamp is another file");
        again.discard();
    }
}
