package cfucli.warren.p2p;

import datapotter.datahelper.Data;

/**
 * What the Windows firewall does with connections coming in to one program on the network it is on now: per
 * protocol "allowed", "blocked", "no rule" (Windows will ask the first time the program listens) or "unknown".
 */
@Data
public final class FirewallFacts extends FirewallFacts_A {
    public static final String ALLOWED = "allowed", BLOCKED = "blocked", NO_RULE = "no rule", UNKNOWN = "unknown";

    String program;
    String network;
    Boolean on;
    String tcp = UNKNOWN;
    String udp = UNKNOWN;
    Boolean admin;
    String error;

    /** True when the next listening socket will raise Windows' "allow this app" question. */
    public boolean willAsk() {
        return Boolean.TRUE.equals(on) && (NO_RULE.equals(tcp) || NO_RULE.equals(udp));
    }

    public boolean blocksSomething() {
        return BLOCKED.equals(tcp) || BLOCKED.equals(udp);
    }
}
