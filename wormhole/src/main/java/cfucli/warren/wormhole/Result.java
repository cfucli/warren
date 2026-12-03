package cfucli.warren.wormhole;

import java.nio.file.Path;
import cfucli.warren.p2p.*;
import datapotter.datahelper.Data;

/** What a finished transfer did: the file or text, its size, how it travelled and what else was tried. */
@Data
public final class Result extends Result_A {
    String code;
    String file;
    String text;
    Long bytes;
    String connection;
    // a nested Via is refused by datahelper 2.0 across modules (datapotter PRP 0016); back to `Via via` once fixed
    Transport transport;
    Route route;
    String attempts;

    public Result via(Via v) {
        if (v != null) transport(v.transport()).route(v.route());
        return this;
    }
    String verifier;
    Long millis;

    public Path path() { return file == null ? null : Path.of(file); }
}
