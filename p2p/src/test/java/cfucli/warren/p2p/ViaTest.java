package cfucli.warren.p2p;

import module java.base;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ViaTest {
    static Via dialled(String host) { return Via.direct(Transport.TCP, new HostPort(host, 4001)); }

    @Test
    void classifiesByAddress() {
        assertEquals(Route.LAN, dialled("192.168.1.66").route());
        assertEquals(Route.LAN, dialled("10.0.0.2").route());
        assertEquals(Route.LAN, dialled("fd12:3456::1").route());
        assertEquals(Route.LAN, dialled("127.0.0.1").route());
        assertEquals(Route.DIRECT, dialled("203.0.113.9").route());
        var v6 = dialled("2001:db8::1");
        assertEquals(Route.DIRECT, v6.route());
        assertTrue(v6.ipv6());
        assertEquals("tcp direct ipv6, dialled [2001:db8::1]:4001", v6.describe());
        var relay = Via.relay(Transport.TCP, new HostPort("transit.example.org", 4001), "public");
        assertEquals("tcp relay (public) transit.example.org:4001", relay.describe());
    }

    @Test
    void raceRecordsEveryOutcome() {
        var race = new Race();
        var lan = race.begin(dialled("192.168.1.66"));
        var v6 = race.begin(dialled("2001:db8::1"));
        var relay = race.begin(Via.relay(Transport.TCP, new HostPort("transit.example.org", 4001), "public"));
        race.failed(v6, new IOException("timed out"));
        race.won(lan);
        race.failed(relay, new IOException("closed"));
        assertEquals(Outcome.WON, lan.outcome());
        assertEquals(Outcome.FAILED, v6.outcome());
        assertEquals("IOException: timed out", v6.reason());
        assertEquals(Outcome.ABANDONED, relay.outcome());
        assertSame(lan, race.winner().orElseThrow());
        race.failed(lan, new IOException("later"));
        assertEquals(Outcome.WON, lan.outcome());
    }
}
