package cfucli.warren.p2p;

import module java.base;
import datapotter.datahelper.Data;

/**
 * One address a peer's QUIC endpoint may be reached at: {@code role} server (dial it) or client (punch towards it),
 * {@code kind} host (an address of the machine itself) or srflx (what a STUN server saw, outside the NAT).
 */
@Data
public final class Candidate extends Candidate_A {
    public static final String SERVER = "server", CLIENT = "client", HOST = "host", SRFLX = "srflx", MAPPED = "mapped";
    public static final String INDEPENDENT = "independent", SYMMETRIC = "symmetric";

    String role;
    String kind;
    String host;
    Integer port;
    String mapping;

    public static Candidate of(String role, String kind, InetSocketAddress a) {
        return new Candidate().role(role).kind(kind).host(Via.compact(a.getAddress())).port(a.getPort());
    }

    public InetSocketAddress address() {
        try {
            return new InetSocketAddress(InetAddress.ofLiteral(host), port);
        } catch (IllegalArgumentException e) {
            return InetSocketAddress.createUnresolved(host, port);
        }
    }

    public String describe() { return role + " " + kind + " " + new HostPort(host, port); }
}
