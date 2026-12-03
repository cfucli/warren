package cfucli.wormhole.session;

import module java.base;
import cfucli.wormhole.WormholeException;
import cfucli.wormhole.crypto.SecretBox;
import cfucli.wormhole.json.Json;

import static cfucli.wormhole.json.Json.*;

/**
 * Our side of the mailbox server: bind, allocate, claim, open, add. Once a mailbox is open, a dropped
 * connection is re-established (same side, claim and open again, unconfirmed messages sent again).
 */
public final class Mailbox implements AutoCloseable {
    static final Map<String, Object> CLOSED = Map.of("type", "-closed");
    static final Duration REPLY_TIMEOUT = Duration.ofSeconds(30);

    public final String side = HexFormat.of().formatHex(SecretBox.random(5));
    final String url, appId, version;
    final Duration reconnectFor;
    final Consumer<String> notices;
    final BlockingQueue<Map<String, Object>> replies = new LinkedBlockingQueue<>();
    final BlockingQueue<Map<String, Object>> messages = new LinkedBlockingQueue<>();
    final Map<String, String> unconfirmed = Collections.synchronizedMap(new LinkedHashMap<>());
    final AtomicBoolean closing = new AtomicBoolean();
    volatile MailboxSocket socket;
    volatile String failure, nameplate, mailbox, motd;
    volatile boolean released;

    Mailbox(String url, String appId, String version, Duration reconnectFor, Consumer<String> notices) {
        this.url = url;
        this.appId = appId;
        this.version = version;
        this.reconnectFor = reconnectFor;
        this.notices = notices;
    }

    public static Mailbox connect(String url, String appId, String version, Duration reconnectFor, Consumer<String> notices)
            throws WormholeException {
        var mb = new Mailbox(url, appId, version, reconnectFor, notices);
        mb.socket = mb.handshake();
        return mb;
    }

    MailboxSocket handshake() throws WormholeException {
        var s = new MailboxSocket(this::dispatch, this::lost).open(url);
        try {
            var welcome = sub(reply("welcome"), "welcome");
            if (str(welcome, "error") != null) throw new WormholeException("mailbox server refused: " + str(welcome, "error"));
            motd = str(welcome, "motd");
            sendOn(s, obj("type", "bind", "appid", appId, "side", side, "client_version", List.of("cfucli-wormhole", version)));
            return s;
        } catch (WormholeException e) {
            s.abort();
            throw e;
        }
    }

    static String rootMessage(Throwable e) {
        while (e.getCause() != null) e = e.getCause();
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    void dispatch(String text) {
        var m = Json.parseObject(text);
        switch (String.valueOf(m.get("type"))) {
            case "ack", "pong" -> {}
            case "message" -> {
                if (side.equals(str(m, "side"))) unconfirmed.remove(str(m, "phase"));
                else messages.add(m);
            }
            case "error" -> fail("mailbox server error: " + str(m, "error"));
            default -> replies.add(m);
        }
    }

    void lost(MailboxSocket s, String why) {
        if (s != socket || closing.get()) return;
        if (mailbox == null || reconnectFor.isZero()) { fail("mailbox " + why); return; }
        notices.accept("mailbox connection lost (" + why + "), reconnecting");
        Thread.ofVirtual().start(() -> reconnect(why));
    }

    void reconnect(String why) {
        var deadline = System.nanoTime() + reconnectFor.toNanos();
        long delay = 1000;
        for (int attempt = 1; !closing.get(); attempt++) {
            if (System.nanoTime() > deadline) {
                fail("lost the mailbox server (" + why + ") and could not reconnect within " + reconnectFor.toSeconds() + " s");
                return;
            }
            try {
                Thread.sleep(delay);
                var s = handshake();
                if (nameplate != null && !released) {
                    sendOn(s, obj("type", "claim", "nameplate", nameplate));
                    reply("claimed");
                }
                synchronized (this) {
                    sendOn(s, obj("type", "open", "mailbox", mailbox));
                    for (var e : List.copyOf(unconfirmed.entrySet())) sendOn(s, obj("type", "add", "phase", e.getKey(), "body", e.getValue()));
                    socket = s;
                }
                notices.accept("mailbox reconnected after " + attempt + " attempt(s)");
                return;
            } catch (InterruptedException e) {
                return;
            } catch (WormholeException e) {
                delay = Math.min(delay * 3 / 2, 60_000);
            }
        }
    }

    void fail(String why) {
        if (failure == null) failure = why;
        replies.add(CLOSED);
        messages.add(CLOSED);
    }

    void send(Map<String, Object> m) throws WormholeException {
        if (failure != null) throw new WormholeException(failure);
        sendOn(socket, m);
    }

    static void sendOn(MailboxSocket s, Map<String, Object> m) throws WormholeException {
        m.put("id", HexFormat.of().formatHex(SecretBox.random(2)));
        s.send(Json.write(m));
    }

    Map<String, Object> reply(String type) throws WormholeException {
        var deadline = System.nanoTime() + REPLY_TIMEOUT.toNanos();
        try {
            while (true) {
                var m = replies.poll(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (m == null) throw new WormholeException("mailbox server did not answer '" + type + "'");
                if (m == CLOSED) { replies.add(CLOSED); throw new WormholeException(failure); }
                if (type.equals(m.get("type"))) return m;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WormholeException("interrupted");
        }
    }

    public String allocate() throws WormholeException {
        send(obj("type", "allocate"));
        return str(reply("allocated"), "nameplate");
    }

    public void claimAndOpen(String nameplate) throws WormholeException {
        send(obj("type", "claim", "nameplate", nameplate));
        var box = str(reply("claimed"), "mailbox");
        send(obj("type", "open", "mailbox", box));
        this.nameplate = nameplate;
        this.mailbox = box;
    }

    /** Sends a message; if the connection is down it waits in {@code unconfirmed} and goes out on reconnect. */
    public synchronized void add(String phase, byte[] body) throws WormholeException {
        var hex = HexFormat.of().formatHex(body);
        unconfirmed.put(phase, hex);
        if (failure != null) throw new WormholeException(failure);
        try {
            sendOn(socket, obj("type", "add", "phase", phase, "body", hex));
        } catch (WormholeException e) {
            if (mailbox == null || reconnectFor.isZero()) throw e;
        }
    }

    /** Next message from the peer (our own echoes are dropped); blocks until one arrives. */
    public Map<String, Object> next() throws WormholeException, InterruptedException {
        var m = messages.take();
        if (m == CLOSED) { messages.add(CLOSED); throw new WormholeException(failure); }
        return m;
    }

    public void release() {
        released = true;
        try {
            send(obj("type", "release", "nameplate", nameplate));
        } catch (WormholeException ignored) {}
    }

    public void close(String mood) {
        if (!closing.compareAndSet(false, true)) return;
        try {
            if (mailbox != null && failure == null) {
                send(obj("type", "close", "mailbox", mailbox, "mood", mood));
                reply("closed");
            }
        } catch (WormholeException ignored) {}
        close();
    }

    @Override
    public void close() {
        closing.set(true);
        if (failure == null) failure = "mailbox closed";
        if (socket != null) socket.abort();
        replies.add(CLOSED);
        messages.add(CLOSED);
    }

    public String motd() { return motd; }
}
