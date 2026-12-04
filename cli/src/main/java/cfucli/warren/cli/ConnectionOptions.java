package cfucli.warren.cli;

import cfucli.warren.wormhole.*;
import picocli.CommandLine.Option;

/** Where to meet the peer and which connections to try; the defaults are the public magic-wormhole servers. */
public final class ConnectionOptions {
    @Option(names = "--mailbox", paramLabel = "URL", description = "Mailbox (rendezvous) server, default ${DEFAULT-VALUE}.")
    String mailbox = new WormholeConfig().mailboxUrl();

    @Option(names = "--relay", paramLabel = "tcp:HOST:PORT", description = "Transit relay, default ${DEFAULT-VALUE}.")
    String relay = new WormholeConfig().transitRelay();

    @Option(names = "--hide-ip", description = "Relay only: never connect directly, so the peer cannot learn your IP address (slower; uses the relay).")
    boolean hideIp;

    @Option(names = "--no-direct", description = "Do not try direct connections; go through the relay.")
    boolean noDirect;

    @Option(names = "--no-relay", description = "Never use the relay.")
    boolean noRelay;

    @Option(names = "--no-dilation", description = "Use the classic protocol even when the peer can dilate.")
    boolean noDilation;

    @Option(names = "--no-quic", description = "Do not try QUIC with hole punching (used only when both ends are warren).")
    boolean noQuic;

    @Option(names = "--no-port-mapping", description = "Do not ask the router (UPnP, NAT-PMP, PCP) to open a port.")
    boolean noPortMapping;

    @Option(names = "--no-tcp-punch", description = "Do not try TCP hole punching (used only when both ends are warren).")
    boolean noTcpPunch;

    @Option(names = "--connect-timeout", paramLabel = "SECONDS", description = "Give up when no connection to the peer comes up in this time, default ${DEFAULT-VALUE}.")
    int connectTimeout = 120;

    @Option(names = {"-v", "--verbose"}, description = "At the end, list every connection tried and what became of it.")
    boolean verbose;

    void report(String verb, Result r) {
        System.err.println(verb + " " + ProgressLine.size(r.bytes() == null ? 0 : r.bytes()) + " in " + r.millis() + " ms via " + r.connection());
        if (verbose && r.attempts() != null)
            for (var a : r.attempts().split("; | \\| ")) System.err.println("  " + a);
    }

    WormholeConfig config() {
        return new WormholeConfig().hideIp(hideIp).mailboxUrl(mailbox).transitRelay(relay)
            .direct(!noDirect).relay(!noRelay).dilation(!noDilation).quic(!noQuic).portMapping(!noPortMapping).tcpPunch(!noTcpPunch).connectTimeoutSeconds(connectTimeout);
    }
}
