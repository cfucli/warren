package cfucli.warren.p2p;

import module java.base;

/**
 * Every candidate connection tried for one connection, with its outcome: which one won, which would also have worked,
 * which failed and why. The record that success rates per method are counted from.
 */
public final class Race {
    final long start = System.nanoTime();
    final List<Attempt> attempts = new CopyOnWriteArrayList<>();

    public Attempt begin(Via via) {
        var a = new Attempt().via(via);
        attempts.add(a);
        return a;
    }

    public void won(Attempt a) { end(a, Outcome.WON, null); }

    public void workedButLost(Attempt a) { end(a, Outcome.WORKED_BUT_LOST, null); }

    public void upgraded(Attempt a) { end(a, Outcome.UPGRADED, null); }

    /** A failure; once another attempt has won, an unfinished attempt counts as abandoned instead. */
    public void failed(Attempt a, Throwable why) {
        var decided = attempts.stream().anyMatch(x -> x.outcome() == Outcome.WON);
        end(a, decided ? Outcome.ABANDONED : Outcome.FAILED, decided ? null : reason(why));
    }

    /** The race is over: every attempt still running is abandoned (or failed, when nothing won). */
    public void settle() {
        for (var a : attempts) failed(a, new IOException("stopped"));
    }

    synchronized void end(Attempt a, Outcome outcome, String reason) {
        if (a.outcome() != Outcome.TRYING) return;
        a.outcome(outcome).reason(reason).millis((System.nanoTime() - start) / 1_000_000);
    }

    public List<Attempt> attempts() { return List.copyOf(attempts); }

    public Optional<Attempt> winner() { return attempts.stream().filter(a -> a.outcome() == Outcome.WON).findFirst(); }

    public String summary() { return attempts.stream().map(Attempt::describe).collect(Collectors.joining("; ")); }

    static String reason(Throwable e) {
        if (e == null) return null;
        var m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }
}
