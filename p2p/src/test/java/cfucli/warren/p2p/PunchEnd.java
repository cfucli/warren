package cfucli.warren.p2p;

import module java.base;

/** One end of {@link PunchTest}: a rendezvous whose every connection says its name and reads the peer's. */
final class PunchEnd implements Closeable {
    final String name;
    final Race race;
    final CompletableFuture<String> met = new CompletableFuture<>();
    final List<Pipe> pipes = new CopyOnWriteArrayList<>();
    QuicRendezvous rendezvous;

    PunchEnd(String name, Race race) {
        this.name = name;
        this.race = race;
    }

    static PunchEnd open(UdpSockets sockets, List<HostPort> stun, Race race, String name) throws IOException {
        var e = new PunchEnd(name, race);
        e.rendezvous = QuicRendezvous.open(sockets, stun, "warren-test", race, e::connected);
        return e;
    }

    void connected(Pipe pipe, Attempt attempt) {
        pipes.add(pipe);
        Thread.ofVirtual().start(() -> {
            try {
                pipe.out().write(name.getBytes());
                pipe.out().flush();
                var peer = new String(pipe.in().readNBytes(1));
                if (!peer.isEmpty() && !peer.equals(name)) {
                    race.won(attempt);
                    met.complete(pipe.via().describe());
                }
            } catch (IOException e) {
                race.failed(attempt, e);
            }
        });
    }

    @Override
    public void close() {
        rendezvous.close();
        for (var p : pipes) p.close();
    }
}
