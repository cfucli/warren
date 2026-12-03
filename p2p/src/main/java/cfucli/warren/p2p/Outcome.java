package cfucli.warren.p2p;

/** What became of one attempt; UPGRADED: it replaced the winner (a relay) later, as a better path. */
public enum Outcome { TRYING, WON, UPGRADED, WORKED_BUT_LOST, FAILED, ABANDONED }
