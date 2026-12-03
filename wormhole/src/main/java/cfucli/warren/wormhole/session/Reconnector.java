package cfucli.warren.wormhole.session;

import module java.base;
import cfucli.warren.wormhole.WormholeException;

import static cfucli.warren.wormhole.json.Json.*;

/** Re-establishes a dropped mailbox connection: growing delay (1 s, x1.5, at most 60 s) until the deadline. */
final class Reconnector {
    private Reconnector() {}

    static void run(Mailbox mb, String why) {
        var deadline = System.nanoTime() + mb.reconnectFor.toNanos();
        long delay = 1000;
        for (int attempt = 1; !mb.closing.get(); attempt++) {
            if (System.nanoTime() > deadline) {
                mb.fail("lost the mailbox server (" + why + ") and could not reconnect within " + mb.reconnectFor.toSeconds() + " s");
                return;
            }
            try {
                Thread.sleep(delay);
                var s = mb.handshake();
                if (mb.nameplate != null && !mb.released) {
                    Mailbox.sendOn(s, obj("type", "claim", "nameplate", mb.nameplate));
                    mb.reply("claimed");
                }
                synchronized (mb) {
                    Mailbox.sendOn(s, obj("type", "open", "mailbox", mb.mailbox));
                    for (var e : List.copyOf(mb.unconfirmed.entrySet())) Mailbox.sendOn(s, obj("type", "add", "phase", e.getKey(), "body", e.getValue()));
                    mb.socket = s;
                }
                mb.notices.accept("mailbox reconnected after " + attempt + " attempt(s)");
                return;
            } catch (InterruptedException e) {
                return;
            } catch (WormholeException e) {
                delay = Math.min(delay * 3 / 2, 60_000);
            }
        }
    }
}
