package cfucli.warren.wormhole.session;

import module java.base;
import cfucli.warren.wormhole.*;
import cfucli.warren.wormhole.crypto.*;
import cfucli.warren.wormhole.json.Json;

import static cfucli.warren.wormhole.json.Json.*;

/**
 * The encrypted channel through a {@link Postbox}: PAKE (or a key both ends already share), version exchange, then
 * numbered app phases and {@code dilate-N} phases, each delivered in order by one reader thread.
 */
public final class Channel {
    static final HexFormat HEX = HexFormat.of();
    static final Map<String, Object> FAILED = Map.of();

    final Postbox mailbox;
    final String appId;
    final Map<String, Object> ourVersions;
    final Set<String> seenPhases = ConcurrentHashMap.newKeySet();
    final Ordered app = new Ordered(), dilate = new Ordered();
    final CompletableFuture<Map<String, Object>> peerVersions = new CompletableFuture<>();
    Spake2 spake;
    volatile byte[] key;
    volatile boolean heardPeer;
    volatile Exception failure;
    long nextOut, nextDilateOut;

    public Channel(Postbox mailbox, String appId, Map<String, Object> ourVersions) {
        this.mailbox = mailbox;
        this.appId = appId;
        this.ourVersions = ourVersions;
    }

    public void startPake(String code) throws WormholeException {
        spake = new Spake2(code, appId);
        mailbox.add("pake", Hkdf.utf8(Json.write(obj("pake_v1", HEX.formatHex(spake.start())))));
    }

    /** Waits for the peer's PAKE message (as long as it takes), derives the key, sends our version, starts the reader. */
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
        begin(early);
    }

    /**
     * Skips PAKE: both ends already hold {@code sharedKey} (at least 32 secret bytes agreed over their own
     * authenticated path). Official clients always run PAKE, so this is for warren ends only.
     */
    public void useSharedKey(byte[] sharedKey) throws WormholeException {
        if (sharedKey.length < 32) throw new IllegalArgumentException("a shared key needs at least 32 bytes");
        key = sharedKey.clone();
        begin(List.of());
    }

    void begin(List<Map<String, Object>> early) throws WormholeException {
        sendEncrypted("version", ourVersions);
        for (var m : early) stash(m);
        Thread.ofVirtual().name("wormhole mailbox reader").start(this::pump);
    }

    void pump() {
        try {
            while (true) stash(mailbox.next());
        } catch (Exception e) {
            failure = e;
            peerVersions.completeExceptionally(e);
            app.fail();
            dilate.fail();
        }
    }

    void stash(Map<String, Object> m) throws WormholeException {
        var phase = str(m, "phase");
        if (phase == null || !seenPhases.add(phase)) return;
        var plain = decrypt(str(m, "side"), phase, str(m, "body"));
        if ("version".equals(phase)) peerVersions.complete(plain);
        else if (phase.matches("\\d+")) app.put(Long.parseLong(phase), plain);
        else if (phase.matches("dilate-\\d+")) dilate.put(Long.parseLong(phase.substring(7)), plain);
    }

    public byte[] verifier() { return Hkdf.derive(key, "wormhole:verifier"); }

    public byte[] deriveKey(String purpose) { return Hkdf.derive(key, purpose); }

    public void send(Map<String, Object> message) throws WormholeException {
        sendEncrypted(Long.toString(nextOut++), message);
    }

    public synchronized void sendDilate(Map<String, Object> message) throws WormholeException {
        sendEncrypted("dilate-" + nextDilateOut++, message);
    }

    synchronized void sendEncrypted(String phase, Map<String, Object> message) throws WormholeException {
        var box = new SecretBox(phaseKey(mailbox.side(), phase));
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
    public Map<String, Object> receive() throws WormholeException, InterruptedException { return take(app); }

    /** Next dilation record from the peer ({@code dilate-0}, {@code dilate-1}, ...), in order. */
    public Map<String, Object> receiveDilate() throws WormholeException, InterruptedException { return take(dilate); }

    Map<String, Object> take(Ordered q) throws WormholeException, InterruptedException {
        var m = q.take();
        if (m != FAILED) return m;
        if (failure instanceof WormholeException we) throw we;
        throw new WormholeException("mailbox reader failed: " + failure);
    }

    /** The peer's version message (blocks until it arrives). */
    public Map<String, Object> peerVersions() throws WormholeException, InterruptedException {
        try {
            return peerVersions.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof WormholeException we) throw we;
            throw new WormholeException("mailbox reader failed: " + e.getCause());
        }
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

    public String mood() { return heardPeer ? "happy" : "lonely"; }
}
