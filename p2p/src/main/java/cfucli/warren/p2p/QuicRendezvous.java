package cfucli.warren.p2p;

import module java.base;

/**
 * QUIC with hole punching, both ways at once. Each end opens a server port and a client port, learns both from
 * outside through STUN, and publishes them as candidates. On the peer's candidates, our client dials every server
 * candidate of theirs while our server sends small punch datagrams to every client candidate of theirs, so that
 * their Initials get through our NAT. Every QUIC connection that comes up (either direction) goes to {@code connected}
 * with its {@link Attempt}; the caller picks the winner.
 */
public final class QuicRendezvous implements Closeable {
    public static final Duration PUNCH_FOR = Duration.ofSeconds(10), PUNCH_EVERY = Duration.ofMillis(200),
        DIAL_TIMEOUT = Duration.ofSeconds(10), STUN_TIMEOUT = Duration.ofMillis(1500);

    final UdpPort server, client;
    final UdpSockets sockets;
    final QuicServer quic;
    final Birthday birthday = new Birthday(this);
    final String alpn;
    final Race race;
    final BiConsumer<Pipe, Attempt> connected;
    final List<Candidate> ours = new ArrayList<>();
    final List<Candidate> theirs = new CopyOnWriteArrayList<>();
    final Set<InetSocketAddress> dialled = ConcurrentHashMap.newKeySet(), punched = ConcurrentHashMap.newKeySet();
    String serverMapping, clientMapping;
    boolean serverSymmetric, clientSymmetric;
    int probeLow = 1024, probeHigh = 65535;
    volatile boolean closed;

    QuicRendezvous(UdpSockets sockets, String alpn, Race race, BiConsumer<Pipe, Attempt> connected) throws IOException {
        this.sockets = sockets;
        this.server = new UdpPort(sockets.open());
        this.client = new UdpPort(sockets.open());
        this.alpn = alpn;
        this.race = race;
        this.connected = connected;
        this.quic = new QuicServer(server, alpn, this::inbound, this::accepted);
    }

    /** Opens both ports and gathers our candidates (STUN in parallel, bounded by {@link #STUN_TIMEOUT}). */
    public static QuicRendezvous open(UdpSockets sockets, List<HostPort> stunServers, String alpn, Race race,
                                      BiConsumer<Pipe, Attempt> connected) throws IOException {
        var r = new QuicRendezvous(sockets, alpn, race, connected);
        var stun = Gather.resolve(stunServers);
        r.serverMapping = r.gather(r.server, Candidate.SERVER, stun);
        r.clientMapping = r.gather(r.client, Candidate.CLIENT, stun);
        r.serverSymmetric = r.serverMapping.contains("symmetric");
        r.clientSymmetric = r.clientMapping.contains("symmetric");
        return r;
    }

    String gather(UdpPort port, String role, List<InetSocketAddress> stun) {
        var host = Gather.host(port);
        var answers = Gather.stun(port, stun, STUN_TIMEOUT);
        for (var a : host) ours.add(Candidate.of(role, Candidate.HOST, a));
        var mapping = Gather.symmetric(answers) ? Candidate.SYMMETRIC : Candidate.INDEPENDENT;
        for (var a : Gather.reflexive(answers, host)) ours.add(Candidate.of(role, Candidate.SRFLX, a).mapping(mapping));
        return Gather.mapping(answers, host);
    }

    public List<Candidate> candidates() { return List.copyOf(ours); }

    public int serverPort() { return server.port(); }

    boolean serverHasSrflx() { return ours.stream().anyMatch(c -> Candidate.SERVER.equals(c.role()) && Candidate.SRFLX.equals(c.kind())); }

    /** Where birthday probes may go (tests narrow it to a simulated NAT's ports). */
    public QuicRendezvous birthdayPorts(int low, int high) {
        probeLow = low;
        probeHigh = high;
        return this;
    }

    /** What STUN said about the NAT in front of our server and client ports. */
    public String nat() { return "server port: " + serverMapping + "; client port: " + clientMapping; }

    /** The peer's candidates (may come in several batches): dial their servers, punch towards their clients. */
    public void peer(List<Candidate> candidates) {
        if (closed) return;
        theirs.addAll(candidates);
        for (var c : candidates) {
            var a = c.address();
            if (a.isUnresolved() || !reachable(a)) continue;
            if (Candidate.SERVER.equals(c.role()) && dialled.add(a)) Thread.ofVirtual().start(() -> dial(c, a));
            if (Candidate.CLIENT.equals(c.role()) && punched.add(a) && punched.size() == 1) Thread.ofVirtual().start(this::punch);
        }
        birthday.consider(theirs);
    }

    /** Skips IPv6 targets when we have no IPv6 address of our own (and the reverse). */
    boolean reachable(InetSocketAddress a) {
        var v6 = a.getAddress() instanceof Inet6Address;
        return ours.stream().anyMatch(o -> o.address().getAddress() instanceof Inet6Address == v6);
    }

    void dial(Candidate c, InetSocketAddress a) {
        var via = switch (String.valueOf(c.kind())) {
            case Candidate.SRFLX -> punchedVia(a, false);
            case Candidate.MAPPED -> Via.direct(Transport.QUIC, a, false).route(Route.MAPPED);
            default -> Via.direct(Transport.QUIC, a, false);
        };
        var attempt = race.begin(via);
        try {
            var pipe = QuicDial.connect(client, a, alpn, via, DIAL_TIMEOUT);
            if (closed) { pipe.close(); race.failed(attempt, null); return; }
            connected.accept(pipe, attempt);
        } catch (Exception e) {
            race.failed(attempt, e);
        }
    }

    void punch() {
        var until = System.nanoTime() + PUNCH_FOR.toNanos();
        while (!closed && System.nanoTime() < until) {
            for (var a : punched) {
                try { server.send(Stun.request(Stun.newTransactionId()), a); } catch (IOException ignored) {}
            }
            try { Thread.sleep(PUNCH_EVERY); } catch (InterruptedException e) { return; }
        }
    }

    /** A connection to our server: LAN or direct when it came from one of their host addresses, punched otherwise. */
    Via inbound(InetSocketAddress from) {
        var host = theirs.stream().anyMatch(c -> Candidate.HOST.equals(c.kind()) && UdpPort.normal(c.address()).equals(from));
        return host ? Via.direct(Transport.QUIC, from, true) : punchedVia(from, true);
    }

    static Via punchedVia(InetSocketAddress a, boolean inbound) {
        return Via.direct(Transport.QUIC, a, inbound).route(Route.PUNCHED);
    }

    void accepted(Pipe pipe) {
        var attempt = race.begin(pipe.via());
        if (closed) { pipe.close(); race.failed(attempt, null); return; }
        connected.accept(pipe, attempt);
    }

    /** Stops punching and dialling; pipes already handed out stay open (each keeps its port) until closed. */
    @Override
    public void close() {
        closed = true;
        quic.close();
        server.release();
        client.release();
    }
}
