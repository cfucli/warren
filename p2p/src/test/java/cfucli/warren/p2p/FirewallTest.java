package cfucli.warren.p2p;

import module java.base;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FirewallTest {

    static FirewallFacts read(String... lines) {
        return Firewall.read(new FirewallFacts(), List.of(lines));
    }

    @Test
    void blockWinsAndProfilesMatter() {
        var f = read("profile|4|True|False", "rule|1|4|256", "rule|0|4|17", "rule|0|2|6", "admin|True");
        assertEquals("public", f.network());
        assertEquals(FirewallFacts.ALLOWED, f.tcp(), "the TCP block rule is for private networks only");
        assertEquals(FirewallFacts.BLOCKED, f.udp());
        assertTrue(f.blocksSomething());
        assertFalse(f.willAsk());
        assertTrue(f.admin());
    }

    @Test
    void noRuleMeansWindowsWillAsk() {
        var f = read("profile|2|True|False", "admin|False");
        assertEquals(FirewallFacts.NO_RULE, f.tcp());
        assertTrue(f.willAsk());
    }

    @Test
    void firewallOffOrShieldsUp() {
        assertEquals(FirewallFacts.ALLOWED, read("profile|4|False|False").tcp());
        assertEquals(FirewallFacts.BLOCKED, read("profile|4|True|True", "rule|1|4|6").tcp());
    }
}
