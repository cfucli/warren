package cfucli.warren.wormhole.session;

import module java.base;
import module java.net.http;
import cfucli.warren.wormhole.WormholeException;

/** One WebSocket to the mailbox server, kept alive with pings (30 s, dead after 70 s without a pong). */
final class MailboxSocket {
    static final long PING_EVERY = 30_000, DEAD_AFTER = 70_000;

    final Consumer<String> onText;
    final BiConsumer<MailboxSocket, String> onLost;
    final StringBuilder partial = new StringBuilder();
    final AtomicBoolean ended = new AtomicBoolean();
    volatile long lastHeard = System.currentTimeMillis();
    WebSocket ws;

    MailboxSocket(Consumer<String> onText, BiConsumer<MailboxSocket, String> onLost) {
        this.onText = onText;
        this.onLost = onLost;
    }

    MailboxSocket open(String url) throws WormholeException {
        try {
            ws = HttpClient.newHttpClient().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15))
                .buildAsync(URI.create(url), listener()).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new WormholeException("cannot reach the mailbox server " + url + ": " + Mailbox.rootMessage(e));
        }
        Thread.ofVirtual().start(this::keepAlive);
        return this;
    }

    synchronized void send(String text) throws WormholeException {
        if (ended.get()) throw new WormholeException("mailbox connection is down");
        try {
            ws.sendText(text, true).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            lost("send failed: " + Mailbox.rootMessage(e));
            throw new WormholeException("cannot send to the mailbox server: " + Mailbox.rootMessage(e));
        }
    }

    void keepAlive() {
        while (!ended.get()) {
            try {
                Thread.sleep(PING_EVERY);
                if (System.currentTimeMillis() - lastHeard > DEAD_AFTER) { lost("no answer to pings for 70 s"); return; }
                synchronized (this) { ws.sendPing(ByteBuffer.allocate(0)).get(30, TimeUnit.SECONDS); }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                lost("ping failed: " + Mailbox.rootMessage(e));
                return;
            }
        }
    }

    void lost(String why) {
        if (!ended.compareAndSet(false, true)) return;
        if (ws != null) ws.abort();
        onLost.accept(this, why);
    }

    void abort() {
        ended.set(true);
        if (ws != null) ws.abort();
    }

    WebSocket.Listener listener() {
        return new WebSocket.Listener() {
            public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                lastHeard = System.currentTimeMillis();
                partial.append(data);
                if (last) {
                    var text = partial.toString();
                    partial.setLength(0);
                    if (!ended.get()) MailboxSocket.this.onText.accept(text);
                }
                w.request(1);
                return null;
            }

            public CompletionStage<?> onBinary(WebSocket w, ByteBuffer data, boolean last) {
                return onText(w, StandardCharsets.UTF_8.decode(data), last);
            }

            public CompletionStage<?> onPong(WebSocket w, ByteBuffer message) {
                lastHeard = System.currentTimeMillis();
                w.request(1);
                return null;
            }

            public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
                lost("server closed the connection (" + code + " " + reason + ")");
                return null;
            }

            public void onError(WebSocket w, Throwable error) {
                lost("connection failed: " + Mailbox.rootMessage(error));
            }
        };
    }
}
