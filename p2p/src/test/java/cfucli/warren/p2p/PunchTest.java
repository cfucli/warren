package cfucli.warren.p2p;

import module java.base;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import cfucli.warren.p2p.SimNat.*;

import static org.junit.jupiter.api.Assertions.*;

/** Two ends, each behind its own simulated NAT, meet through QUIC hole punching (or, where NAT theory says no, do not). */
class PunchTest {
    static final Mapping EIM = Mapping.ENDPOINT_INDEPENDENT, SYMMETRIC = Mapping.ADDRESS_AND_PORT_DEPENDENT;
    static final Filtering ANY = Filtering.ENDPOINT_INDEPENDENT, ADDR = Filtering.ADDRESS_DEPENDENT, PORT = Filtering.ADDRESS_AND_PORT_DEPENDENT;

    static List<Arguments> cases() {
        return List.of(
            Arguments.of(EIM, ANY, EIM, ANY, true),
            Arguments.of(EIM, PORT, EIM, PORT, true),
            Arguments.of(EIM, ADDR, EIM, PORT, true),
            Arguments.of(SYMMETRIC, PORT, EIM, ANY, true),
            Arguments.of(SYMMETRIC, PORT, EIM, ADDR, true),
            Arguments.of(SYMMETRIC, PORT, EIM, PORT, true),
            Arguments.of(SYMMETRIC, PORT, SYMMETRIC, PORT, false));
    }

    @ParameterizedTest(name = "{0}/{1} with {2}/{3}: connects={4}")
    @MethodSource("cases")
    void punches(Mapping ma, Filtering fa, Mapping mb, Filtering fb, boolean expected) throws Exception {
        try (var stun1 = new StunServer(); var stun2 = new StunServer(); var natA = new SimNat(ma, fa); var natB = new SimNat(mb, fb)) {
            var stun = List.of(stun1.address(), stun2.address());
            var raceA = new Race();
            var raceB = new Race();
            var a = PunchEnd.open(natA, stun, raceA, "A");
            var b = PunchEnd.open(natB, stun, raceB, "B");
            a.rendezvous.birthdayPorts(natB.low, natB.high);
            b.rendezvous.birthdayPorts(natA.low, natA.high);
            var t0 = System.nanoTime();
            a.rendezvous.peer(b.rendezvous.candidates());
            b.rendezvous.peer(a.rendezvous.candidates());
            var met = a.met.completeOnTimeout(null, expected ? 15 : 6, TimeUnit.SECONDS).get();
            var ms = (System.nanoTime() - t0) / 1_000_000;
            System.out.printf("%s / %s: %s after %d ms; A %s; A: %s%n", natA, natB, met == null ? "no connection" : "met via " + met,
                ms, a.rendezvous.nat(), raceA.summary());
            assertEquals(expected, met != null, raceA.summary() + " | " + raceB.summary());
            a.close();
            b.close();
        }
    }

}
