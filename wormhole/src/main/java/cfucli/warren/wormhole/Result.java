package cfucli.warren.wormhole;

import java.nio.file.Path;
import datapotter.datahelper.Data;

/** What a finished transfer did: the file or text, its size, how it travelled. */
@Data
public final class Result extends Result_A {
    String code;
    String file;
    String text;
    Long bytes;
    String connection;
    String verifier;
    Long millis;

    public Path path() { return file == null ? null : Path.of(file); }
}
