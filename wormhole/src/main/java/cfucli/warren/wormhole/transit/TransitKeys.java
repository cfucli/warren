package cfucli.warren.wormhole.transit;

import module java.base;
import cfucli.warren.wormhole.crypto.Hkdf;

/** Everything derived from the transit key: handshakes, the relay token, the two record keys. */
public final class TransitKeys {
    static final HexFormat HEX = HexFormat.of();

    final byte[] transitKey;

    public TransitKeys(byte[] transitKey) { this.transitKey = transitKey; }

    String hex(String purpose) { return HEX.formatHex(Hkdf.derive(transitKey, purpose)); }

    byte[] senderHandshake() { return ascii("transit sender " + hex("transit_sender") + " ready\n\n"); }

    byte[] receiverHandshake() { return ascii("transit receiver " + hex("transit_receiver") + " ready\n\n"); }

    public byte[] relayHandshakeBytes(String side) { return relayHandshake(side); }

    byte[] relayHandshake(String side) { return ascii("please relay " + relayToken() + " for side " + side + "\n"); }

    public String relayToken() { return hex("transit_relay_token"); }

    byte[] recordKey(boolean sender) {
        return Hkdf.derive(transitKey, sender ? "transit_record_sender_key" : "transit_record_receiver_key");
    }

    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
}
