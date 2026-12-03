package cfucli.warren.p2p;

import datapotter.datahelper.Data;

/** One candidate in a {@link Race}: how it connects, what became of it, and when (milliseconds after the race started). */
@Data
public final class Attempt extends Attempt_A {
    Via via;
    Outcome outcome = Outcome.TRYING;
    String reason;
    Long millis;

    public String describe() {
        return via.describe() + ": " + outcome.name().toLowerCase().replace('_', ' ')
            + (millis == null ? "" : " after " + millis + " ms") + (reason == null ? "" : " (" + reason + ")");
    }
}
