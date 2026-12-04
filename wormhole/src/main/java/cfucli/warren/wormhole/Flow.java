package cfucli.warren.wormhole;

import module java.base;
import cfucli.warren.wormhole.dilation.*;
import cfucli.warren.wormhole.json.Json;
import cfucli.warren.wormhole.session.*;
import cfucli.warren.p2p.*;
import cfucli.warren.wormhole.transit.*;

import static cfucli.warren.wormhole.json.Json.*;

/** What sending and receiving share: the mailbox, the channel, transit setup, progress reports. */
abstract class Flow {
    static final String VERSION = "0.1";
    static final int RECORD = 1 << 16;

    final WormholeConfig cfg;
    final Consumer<Progress> listener;
    UdpSockets udpSockets = UdpSockets.SYSTEM;
    final long started = System.nanoTime();
    Transfer transfer;
    Mailbox mailbox;
    Channel channel;
    String nameplate;
    long lastReport, lastDone, lastTotal;
    Stage lastStage = Stage.WAITING_FOR_PEER;

    Flow(WormholeConfig cfg, Consumer<Progress> listener) {
        this.cfg = Boolean.TRUE.equals(cfg.hideIp()) ? cfg.direct(false).quic(false).portMapping(false).tcpPunch(false).relay(true).relayDelayMillis(0) : cfg;
        this.listener = listener == null ? p -> {} : listener;
    }

    void report(Stage stage, long done, long total, String detail) {
        lastStage = stage;
        lastDone = done;
        lastTotal = total;
        var now = System.nanoTime();
        if (stage == Stage.TRANSFERRING && done < total && now - lastReport < 200_000_000L) return;
        lastReport = now;
        try {
            listener.accept(new Progress().stage(stage).code(transfer == null ? null : transfer.code()).done(done).total(total).detail(detail));
        } catch (RuntimeException ignored) {}
    }

    Mailbox openMailbox() throws WormholeException {
        mailbox = Mailbox.connect(cfg.mailboxUrl(), cfg.appId(), VERSION, Duration.ofSeconds(cfg.mailboxReconnectSeconds()),
            notice -> report(Stage.WAITING_FOR_PEER, 0, 0, notice));
        channel = new Channel(mailbox, cfg.appId(), ourVersions());
        return mailbox;
    }

    void keyExchange(String code) throws WormholeException, InterruptedException {
        channel.startPake(code);
        report(Stage.WAITING_FOR_PEER, 0, 0, mailbox.motd());
        channel.awaitKey();
        mailbox.release();
        report(Stage.KEY_ESTABLISHED, 0, 0, "verifier " + HexFormat.of().formatHex(channel.verifier()));
    }

    Result run(Callable<Result> body) throws Exception {
        var mood = "lonely";
        try {
            var r = body.call();
            mood = "happy";
            return r.code(transfer.code()).verifier(HexFormat.of().formatHex(channel.verifier()))
                .millis((System.nanoTime() - started) / 1_000_000);
        } catch (WrongCodeException e) {
            mood = "scary";
            throw e;
        } catch (Exception e) {
            if (channel != null && channel.heardPeer()) mood = "errory";
            throw e;
        } finally {
            if (mailbox != null) mailbox.close(mood);
        }
    }

    Connector connector(boolean sender) throws IOException {
        return transfer.track(new Connector(channel.deriveKey(cfg.appId() + "/transit-key"), sender, cfg.direct()));
    }

    List<HostPort> stunServers() { return hostPorts(cfg.stunServers()); }

    static List<HostPort> hostPorts(String s) {
        return s == null || s.isBlank() ? List.of() : Arrays.stream(s.split("[,\\s]+")).filter(x -> !x.isBlank()).map(HostPort::parse).toList();
    }

    HostPort ourRelay() {
        return cfg.relay() && cfg.transitRelay() != null && !cfg.transitRelay().isBlank() ? HostPort.parse(cfg.transitRelay()) : null;
    }

    Map<String, Object> transitMessage(Connector c) {
        return obj("transit", Hints.ours(c.port(), ourRelay()));
    }

    RecordPipe connect(Connector c, Hints theirs) throws WormholeException, InterruptedException {
        report(Stage.CONNECTING, 0, 0, "direct " + theirs.direct + ", relays " + theirs.relays);
        var relays = new LinkedHashSet<HostPort>();
        if (ourRelay() != null) relays.add(ourRelay());
        if (cfg.relay()) relays.addAll(theirs.relays);
        if (!cfg.direct()) theirs.direct.clear();
        var pipe = c.connect(theirs, relays, Duration.ofMillis(cfg.relayDelayMillis()), Duration.ofSeconds(cfg.connectTimeoutSeconds()));
        return transfer.track(pipe);
    }

    static void peerError(Map<String, Object> m) throws WormholeException {
        if (m.containsKey("error")) throw new WormholeException("the peer stopped the transfer: " + m.get("error"));
    }

    static String json(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    /** "send" or "receive" for transfer-v2, or null when this flow never dilates (text). */
    abstract String mode();

    Map<String, Object> ourVersions() {
        if (!cfg.dilation() || mode() == null) return obj("app_versions", obj());
        var v = new LinkedHashMap<String, Object>(Abilities.versionFields(cfg.quic(), cfg.tcpPunch()));
        v.put("app_versions", V2.versions(mode()));
        return v;
    }

    /** Both sides speak transfer-v2 over dilation; otherwise the classic transit protocol is used. */
    boolean dilated(Map<String, Object> peerVersions) {
        return cfg.dilation() && mode() != null && Abilities.supported(peerVersions) && V2.offered(peerVersions);
    }

    Dilation dilate() throws IOException, InterruptedException {
        report(Stage.CONNECTING, 0, 0, "dilating");
        var d = transfer.track(new Dilation(channel, ourRelay(), cfg.direct(), Duration.ofMillis(cfg.relayDelayMillis()), this::note));
        if (cfg.quic()) d.paths().quic(stunServers(), Duration.ofMillis(cfg.quicDelayMillis()), Duration.ofMillis(cfg.quicRelayDelayMillis())).udpSockets(udpSockets);
        d.paths().portMapping(cfg.portMapping());
        if (cfg.tcpPunch()) d.paths().tcpPunch(hostPorts(cfg.tcpStunServers()));
        if (cfg.relay() && cfg.wsRelay() != null && !cfg.wsRelay().isBlank()) d.paths().wsRelays(List.of(URI.create(cfg.wsRelay())));
        d.start().awaitConnected(Duration.ofSeconds(cfg.connectTimeoutSeconds()));
        return d;
    }

    /** A notice from below (a reconnect, say), reported with the current progress numbers. */
    void note(String notice) {
        if (lastStage == Stage.DONE) return;
        lastReport = 0;
        report(lastStage, lastDone, lastTotal, notice);
    }

    static Map<String, Object> ack(String sha256) { return Json.obj("ack", "ok", "sha256", sha256); }
}
