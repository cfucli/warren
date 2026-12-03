package cfucli.wormhole;

import datapotter.datahelper.Data;

/** Where to meet the peer and how to connect. The defaults are the public magic-wormhole servers. */
@Data
public final class WormholeConfig extends WormholeConfig_A {
    String mailboxUrl = "ws://relay.magic-wormhole.io:4000/v1";
    String transitRelay = "tcp:transit.magic-wormhole.io:4001";
    String appId = "lothar.com/wormhole/text-or-file-xfer";
    Integer codeWords = 2;
    Boolean direct = true;
    Boolean relay = true;
    Integer relayDelayMillis = 2000;
    Integer connectTimeoutSeconds = 120;
    Integer mailboxReconnectSeconds = 600;
}
