package cfucli.wormhole.session;

import module java.base;
import module java.net.http;
import cfucli.wormhole.WormholeException;
import cfucli.wormhole.crypto.SecretBox;
import cfucli.wormhole.json.Json;

import static cfucli.wormhole.json.Json.*;

/** One WebSocket to the mailbox (rendezvous) server, bound to one appid and side. */
public final class Mailbox implements AutoCloseable {
    static final Map<String, Object> CLOSED = Map.of("type", "-closed");
    static final Duration REPLY_TIMEOUT = Duration.ofSeconds(30);

    public final String side = HexFormat.of().formatHex(SecretBox.random(5));
    final BlockingQueue<Map<String, Object>> replies = new LinkedBlockingQueue<>();
    final BlockingQueue<Map<String, Object>> messages = new LinkedBlockingQueue<>();
    final StringBuilder partial = new StringBuilder();
    volatile String failure;
    WebSocket ws;
    String mailbox, motd;

    public static Mailbox connect(String url, String appId, String version) throws WormholeException {
        var mb = new Mailbox();
        try {
            mb.ws = HttpClient.newHttpClient().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15))
                .buildAsync(URI.create(url), mb.listener()).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new WormholeException("cannot reach the mailbox server " + url + ": " + rootMessage(e));
        }
        var welcome = sub(mb.reply("welcome"), "welcome");
        if (str(welcome, "error") != null) throw new WormholeException("mailbox server refused: " + str(welcome, "error"));
        mb.motd = str(welcome, "motd");
        mb.send(obj("type", "bind", "appid", appId, "side", mb.side, "client_version", List.of("cfucli-wormhole", version)));
        return mb;
    }

    static String rootMessage(Throwable e) {
        while (e.getCause() != null) e = e.getCause();
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    WebSocket.Listener listener() {
        return new WebSocket.Listener() {
            public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                partial.append(data);
                if (last) { dispatch(partial.toString()); partial.setLength(0); }
                w.request(1);
                return null;
            }

            public CompletionStage<?> onBinary(WebSocket w, ByteBuffer data, boolean last) {
                return onText(w, StandardCharsets.UTF_8.decode(data), last);
            }

            public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
                fail("mailbox server closed the connection (" + code + " " + reason + ")");
                return null;
            }

            public void onError(WebSocket w, Throwable error) {
                fail("mailbox connection failed: " + rootMessage(error));
            }
        };
    }

    void dispatch(String text) {
        var m = Json.parseObject(text);
        switch (String.valueOf(m.get("type"))) {
            case "ack", "pong" -> {}
            case "message" -> { if (!side.equals(str(m, "side"))) messages.add(m); }
            case "error" -> fail("mailbox server error: " + str(m, "error"));
            default -> replies.add(m);
        }
    }

    void fail(String why) {
        if (failure == null) failure = why;
        replies.add(CLOSED);
        messages.add(CLOSED);
    }

    synchronized void send(Map<String, Object> m) throws WormholeException {
        if (failure != null) throw new WormholeException(failure);
        m.put("id", HexFormat.of().formatHex(SecretBox.random(2)));
        try {
            ws.sendText(Json.write(m), true).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new WormholeException("cannot send to the mailbox server: " + rootMessage(e));
        }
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
        mailbox = str(reply("claimed"), "mailbox");
        send(obj("type", "open", "mailbox", mailbox));
    }

    public void add(String phase, byte[] body) throws WormholeException {
        send(obj("type", "add", "phase", phase, "body", HexFormat.of().formatHex(body)));
    }

    /** Next message from the peer (our own echoes are dropped); blocks until one arrives. */
    public Map<String, Object> next() throws WormholeException, InterruptedException {
        var m = messages.take();
        if (m == CLOSED) { messages.add(CLOSED); throw new WormholeException(failure); }
        return m;
    }

    public void release(String nameplate) {
        try {
            send(obj("type", "release", "nameplate", nameplate));
        } catch (WormholeException ignored) {}
    }

    final AtomicBoolean closing = new AtomicBoolean();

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
        if (failure == null) failure = "mailbox closed";
        if (ws != null) ws.abort();
        replies.add(CLOSED);
        messages.add(CLOSED);
    }

    public String motd() { return motd; }
}
