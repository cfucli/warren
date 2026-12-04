package cfucli.warren.wormhole;

import datapotter.datahelper.Data;

/** Where to meet the peer and how to connect. The defaults are the public magic-wormhole servers. */
@Data
public final class WormholeConfig extends WormholeConfig_A {
    String mailboxUrl = "wss://relay.magic-wormhole.io/v1";
    String transitRelay = "tcp:transit.magic-wormhole.io:4001";
    String appId = "lothar.com/wormhole/text-or-file-xfer";
    Integer codeWords = 2;
    String code;
    /** Relay only: never connect to the peer directly and tell it no address, so it cannot learn our IP. */
    Boolean hideIp = false;
    Boolean direct = true;
    Boolean relay = true;
    Integer relayDelayMillis = 2000;
    Integer connectTimeoutSeconds = 120;
    Integer mailboxReconnectSeconds = 600;
    Boolean dilation = true;
    Boolean quic = true;
    String stunServers = "stun.cloudflare.com:3478,stun.l.google.com:19302";
    Integer quicDelayMillis = 500;
    Integer quicRelayDelayMillis = 3000;
    Boolean portMapping = true;
    String wsRelay;
    Boolean tcpPunch = true;
    String tcpStunServers = "stun.nextcloud.com:443";
}
