package cfucli.warren.cli;

import cfucli.warren.wormhole.WormholeConfig;
import picocli.CommandLine.Option;

/** Where to meet the peer and which connections to try; the defaults are the public magic-wormhole servers. */
public final class ConnectionOptions {
    @Option(names = "--mailbox", paramLabel = "URL", description = "Mailbox (rendezvous) server, default ${DEFAULT-VALUE}.")
    String mailbox = new WormholeConfig().mailboxUrl();

    @Option(names = "--relay", paramLabel = "tcp:HOST:PORT", description = "Transit relay, default ${DEFAULT-VALUE}.")
    String relay = new WormholeConfig().transitRelay();

    @Option(names = "--no-direct", description = "Do not try direct connections; go through the relay.")
    boolean noDirect;

    @Option(names = "--no-relay", description = "Never use the relay.")
    boolean noRelay;

    @Option(names = "--no-dilation", description = "Use the classic protocol even when the peer can dilate.")
    boolean noDilation;

    WormholeConfig config() {
        return new WormholeConfig().mailboxUrl(mailbox).transitRelay(relay)
            .direct(!noDirect).relay(!noRelay).dilation(!noDilation);
    }
}
