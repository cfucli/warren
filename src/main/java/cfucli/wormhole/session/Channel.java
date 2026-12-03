package cfucli.wormhole.session;

import module java.base;
import cfucli.wormhole.*;
import cfucli.wormhole.crypto.*;
import cfucli.wormhole.json.Json;

import static cfucli.wormhole.json.Json.*;

/** The encrypted, ordered message channel through the mailbox: PAKE, version exchange, numbered app phases. */
public final class Channel {
    static final HexFormat HEX = HexFormat.of();

    final Mailbox mailbox;
    final String appId;
    final TreeMap<Long, Map<String, Object>> pending = new TreeMap<>();
    final Set<String> seenPhases = new HashSet<>();
    Spake2 spake;
    byte[] key;
    long nextOut, nextIn;
    boolean heardPeer;
    Map<String, Object> peerVersions;

    public Channel(Mailbox mailbox, String appId) {
        this.mailbox = mailbox;
        this.appId = appId;
    }

    public void startPake(String code) throws WormholeException {
        spake = new Spake2(code, appId);
        mailbox.add("pake", Hkdf.utf8(Json.write(obj("pake_v1", HEX.formatHex(spake.start())))));
    }

    /** Waits for the peer's PAKE message (as long as it takes), derives the key and sends our version. */
    public void awaitKey() throws WormholeException, InterruptedException {
        var early = new ArrayList<Map<String, Object>>();
        while (key == null) {
            var m = mailbox.next();
            if (!"pake".equals(str(m, "phase"))) { early.add(m); continue; }
            var body = Json.parseObject(new String(HEX.parseHex(str(m, "body")), StandardCharsets.UTF_8));
            var peer = str(body, "pake_v1");
            if (peer == null) throw new WrongCodeException();
            try {
                key = spake.finish(HEX.parseHex(peer));
            } catch (IllegalArgumentException e) {
                throw new WormholeException("bad PAKE message from the peer: " + e.getMessage());
            }
            seenPhases.add("pake");
        }
        sendEncrypted("version", obj("app_versions", obj()));
        for (var m : early) stash(m);
    }

    public byte[] verifier() { return Hkdf.derive(key, "wormhole:verifier"); }

    public byte[] deriveKey(String purpose) { return Hkdf.derive(key, purpose); }

    public void send(Map<String, Object> message) throws WormholeException {
        sendEncrypted(Long.toString(nextOut++), message);
    }

    void sendEncrypted(String phase, Map<String, Object> message) throws WormholeException {
        var box = new SecretBox(phaseKey(mailbox.side, phase));
        mailbox.add(phase, box.sealWithRandomNonce(Hkdf.utf8(Json.write(message))));
    }

    byte[] phaseKey(String side, String phase) {
        var purpose = new ByteArrayOutputStream();
        purpose.writeBytes(Hkdf.utf8("wormhole:phase:"));
        purpose.writeBytes(Hkdf.sha256(Hkdf.utf8(side)));
        purpose.writeBytes(Hkdf.sha256(Hkdf.utf8(phase)));
        return Hkdf.derive(key, purpose.toByteArray());
    }

    /** Next application message from the peer, in phase order. */
    public Map<String, Object> receive() throws WormholeException, InterruptedException {
        while (!pending.containsKey(nextIn)) {
            var m = mailbox.next();
            stash(m);
        }
        return pending.remove(nextIn++);
    }

    void stash(Map<String, Object> m) throws WormholeException {
        var phase = str(m, "phase");
        if (phase == null || !seenPhases.add(phase)) return;
        var plain = decrypt(str(m, "side"), phase, str(m, "body"));
        if ("version".equals(phase)) { peerVersions = plain; return; }
        if (phase.chars().allMatch(Character::isDigit)) pending.put(Long.parseLong(phase), plain);
    }

    Map<String, Object> decrypt(String side, String phase, String bodyHex) throws WormholeException {
        try {
            var plain = new SecretBox(phaseKey(side, phase)).openWithNonce(HEX.parseHex(bodyHex));
            heardPeer = true;
            return Json.parseObject(new String(plain, StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new WrongCodeException();
        }
    }

    public boolean heardPeer() { return heardPeer; }

    public Map<String, Object> peerVersions() { return peerVersions; }

    public String mood() { return heardPeer ? "happy" : "lonely"; }
}
