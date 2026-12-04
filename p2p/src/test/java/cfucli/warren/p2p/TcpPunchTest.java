package cfucli.warren.p2p;

import module java.base;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Two TcpPunch ends on loopback (no NAT): each learns its mapping over TCP STUN and connects to the other's. */
class TcpPunchTest {
    @Test
    void endsMeet() throws Exception {
        try (var stun = new StunServer()) {
            var raceA = new Race();
            var raceB = new Race();
            var gotA = new LinkedBlockingQueue<Pipe>();
            var gotB = new LinkedBlockingQueue<Pipe>();
            try (var a = TcpPunch.open(List.of(stun.tcpAddress()), raceA, (p, at) -> gotA.add(p));
                 var b = TcpPunch.open(List.of(stun.tcpAddress()), raceB, (p, at) -> gotB.add(p))) {
                assertEquals(a.port, a.mapped().getPort());
                a.punch(b.mapped());
                b.punch(a.mapped());
                var pa = gotA.poll(10, TimeUnit.SECONDS);
                var pb = gotB.poll(10, TimeUnit.SECONDS);
                assertNotNull(pa, raceA.summary());
                assertNotNull(pb, raceB.summary());
                assertEquals(Route.PUNCHED, pa.via().route());
                for (var p : List.of(pa, pb)) p.close();
            }
        }
    }
}
