package cfucli.warren.cli;

import module java.base;
import cfucli.warren.wormhole.*;

/** Progress on stderr: one line per stage change, the byte count at most every half second, details as they come. */
final class ProgressLine implements Consumer<Progress> {
    Stage lastStage;
    String lastDetail;
    long lastPrint;

    @Override
    public synchronized void accept(Progress p) {
        var now = System.currentTimeMillis();
        var changed = p.stage() != lastStage || !Objects.equals(p.detail(), lastDetail);
        if (!changed && now - lastPrint < 500 && !Objects.equals(p.done(), p.total())) return;
        lastStage = p.stage();
        lastDetail = p.detail();
        lastPrint = now;
        System.err.println(describe(p));
    }

    static String describe(Progress p) {
        var line = new StringJoiner("  ");
        line.add(p.stage().name().toLowerCase().replace('_', ' '));
        if (p.total() != null && p.total() > 0)
            line.add("%s / %s (%d%%)".formatted(size(p.done()), size(p.total()), p.done() * 100 / p.total()));
        if (p.detail() != null) line.add(p.detail());
        return line.toString();
    }

    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1 << 20) return "%.1f KiB".formatted(bytes / 1024.0);
        if (bytes < 1 << 30) return "%.1f MiB".formatted(bytes / 1048576.0);
        return "%.2f GiB".formatted(bytes / 1073741824.0);
    }
}
