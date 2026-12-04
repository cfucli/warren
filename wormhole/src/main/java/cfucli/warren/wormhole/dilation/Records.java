package cfucli.warren.wormhole.dilation;

import module java.base;
import cfucli.warren.wormhole.crypto.SecretBox;

/** What an inbound record does: PING is answered, ACK retires our queue, OPEN/DATA/CLOSE reach the subchannels. */
final class Records {
    private Records() {}

    static void dispatch(Dilation d, Link l, Rec r) throws IOException, InterruptedException {
        switch (r.type) {
            case Rec.PING -> l.send(Rec.pong(r.body));
            case Rec.ACK -> d.streams.acked(r.seq);
            case Rec.OPEN, Rec.DATA, Rec.CLOSE -> {
                if (!d.streams.inbound(r)) return;
                switch (r.type) {
                    case Rec.OPEN -> {
                        var sc = new Subchannel(d, r.scid, r.subprotocol());
                        d.subchannels.put(r.scid, sc);
                        d.queueFor(sc.subprotocol).add(sc);
                    }
                    case Rec.DATA -> {
                        var sc = d.subchannels.get(r.scid);
                        if (sc != null) sc.remoteData(r.body);
                    }
                    default -> {
                        var sc = d.subchannels.get(r.scid);
                        if (sc != null) sc.remoteClose();
                    }
                }
            }
            default -> {}
        }
    }

    static void readLoop(Dilation d, Link l) {
        try {
            while (true) dispatch(d, l, l.read());
        } catch (Exception e) {
            l.close();
            Control.lost(d, l);
        }
    }

    static void keepAlive(Dilation d, Link l) {
        try {
            while (d.link == l && !l.closed) {
                Thread.sleep(d.paths.pingEvery);
                if (System.currentTimeMillis() - l.lastHeard > d.paths.deadAfter.toMillis()) {
                    l.close();
                    Control.lost(d, l);
                    return;
                }
                l.send(Rec.ping(SecretBox.random(4)));
            }
        } catch (InterruptedException ignored) {}
    }
}
