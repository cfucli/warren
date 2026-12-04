package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.p2p.*;

/**
 * How a {@link Dilation} may reach the peer: direct TCP, our relays (TCP and WebSocket), QUIC with hole punching,
 * port mapping on the router, and what the peer said it understands. Set before {@link Dilation#start}.
 */
public final class DilationPaths {
    HostPort relay;
    boolean direct = true;
    Duration relayDelay = Duration.ofSeconds(2), quicDelay = Duration.ZERO, quicRelayDelay, retry;
    Duration pingEvery = Duration.ofSeconds(30), deadAfter = Duration.ofSeconds(60);
    List<HostPort> stun = List.of(), tcpStun = List.of();
    List<URI> wsRelays = List.of();
    UdpSockets udpSockets = UdpSockets.SYSTEM;
    PortMapper mapper;
    boolean quic, quicWithPeer, upgradeWithPeer, tcpPunch, tcpPunchWithPeer;

    /** Our TCP transit relay (relay-v1), dialled after {@code delay} when a direct connection may still come. */
    public DilationPaths relay(HostPort relay, Duration delay) {
        this.relay = relay;
        this.relayDelay = delay;
        return this;
    }

    public DilationPaths direct(boolean on) {
        direct = on;
        return this;
    }

    /** Also try QUIC with hole punching, when the peer offers it too ({@code warren-quic-v1}); after {@code delay} when TCP direct is possible. */
    public DilationPaths quic(List<HostPort> stunServers, Duration delay, Duration relayDelayWithQuic) {
        quic = true;
        stun = stunServers;
        quicDelay = delay;
        quicRelayDelay = relayDelayWithQuic;
        return this;
    }

    /** Also try TCP hole punching with a warren peer that offers it, learning our mapping from these STUN servers over TCP. */
    public DilationPaths tcpPunch(List<HostPort> stunServersOverTcp) {
        tcpPunch = !stunServersOverTcp.isEmpty();
        tcpStun = stunServersOverTcp;
        return this;
    }

    /** WebSocket transit relays of ours (relay-v2 hints), dialled like the TCP relay. */
    public DilationPaths wsRelays(List<URI> urls) {
        wsRelays = urls;
        return this;
    }

    /** Ask the router (PCP, NAT-PMP, UPnP) to open our listener ports; mappings are removed when the dilation closes. */
    public DilationPaths portMapping(boolean on) {
        mapper = on ? new PortMapper() : null;
        return this;
    }

    /** A generation that has not connected after this long is replaced by a fresh one (new addresses, new
     *  punching), for connections meant to outlive network changes. Off by default. */
    public DilationPaths retryEvery(Duration every) {
        retry = every;
        return this;
    }

    /** How often the Leader pings, and how long a connection may stay silent (nothing received at all, data
     *  included) before it is given up and a new generation starts. A path that dies without a reset (a network
     *  switched off, a laptop moved to another Wi-Fi) is noticed only after {@code deadAfter}. Default 30 s and 60 s. */
    public DilationPaths keepAlive(Duration every, Duration deadAfter) {
        pingEvery = every;
        this.deadAfter = deadAfter;
        return this;
    }

    /** Where QUIC's UDP sockets come from (a simulated NAT in tests). */
    public DilationPaths udpSockets(UdpSockets sockets) {
        udpSockets = sockets;
        return this;
    }

    /** When both ends punch QUIC, the relay may wait a little longer: it is the last resort. */
    Duration relayDelay() { return quicWithPeer && quicRelayDelay != null ? quicRelayDelay : relayDelay; }

    void peer(Map<String, Object> peerVersions) {
        quicWithPeer = quic && Abilities.offered(peerVersions, QuicHints.TYPE);
        upgradeWithPeer = Abilities.offered(peerVersions, Abilities.UPGRADE);
        tcpPunchWithPeer = tcpPunch && Abilities.offered(peerVersions, GenerationTcpPunch.TYPE);
    }

    void close() { if (mapper != null) mapper.close(); }
}
