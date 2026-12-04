package cfucli.warren.wormhole;

import module java.base;
import cfucli.warren.wormhole.json.Json;
import cfucli.warren.wormhole.session.Codes;
import cfucli.warren.wormhole.transit.*;

import static cfucli.warren.wormhole.json.Json.*;

/** The sending side: allocate a code, offer text, a file or a zipped directory, stream it, check the receiver's hash. */
final class SendFlow extends Flow {
    final Path path;
    final String text;

    SendFlow(WormholeConfig cfg, Path path, String text, Consumer<Progress> listener) {
        super(cfg, listener);
        this.path = path;
        this.text = text;
    }

    Transfer start() throws WormholeException {
        if (path != null && !Files.isReadable(path)) throw new WormholeException("cannot read " + path);
        openMailbox();
        try {
            nameplate = cfg.code() != null ? Codes.nameplate(cfg.code()) : mailbox.allocate();
            mailbox.claimAndOpen(nameplate);
        } catch (WormholeException e) {
            mailbox.close();
            throw e;
        }
        transfer = new Transfer(cfg.code() != null ? cfg.code() : nameplate + "-" + Codes.words(Math.max(1, cfg.codeWords())));
        transfer.track(mailbox);
        return transfer.start(() -> run(this::send));
    }

    String mode() { return text == null ? "send" : null; }

    Result send() throws Exception {
        keyExchange(transfer.code());
        if (text != null) return sendText();
        var peer = channel.peerVersions();
        if (dilated(peer)) return new DilatedSend(this, path, V2.resumable(peer)).run();
        Path zip = null;
        try {
            var dir = Files.isDirectory(path);
            if (dir) zip = Zips.zipToTemp(path);
            var payload = dir ? zip : path;
            var size = Files.size(payload);
            var offer = dir ? Zips.offer(path, zip) : obj("file", obj("filename", path.getFileName().toString(), "filesize", size));
            var connector = connector(true);
            channel.send(transitMessage(connector));
            channel.send(obj("offer", offer));
            var theirs = awaitFileAck();
            Thread.ofVirtual().start(() -> mailbox.close("happy"));
            var pipe = connect(connector, theirs);
            var sha = stream(pipe, payload, size);
            report(Stage.VERIFYING, size, size, pipe.description());
            var ack = Json.parseObject(json(pipe.read()));
            if (!"ok".equals(str(ack, "ack"))) throw new WormholeException("the receiver did not confirm: " + ack);
            var theirSha = str(ack, "sha256");
            if (theirSha != null && !theirSha.equalsIgnoreCase(sha))
                throw new WormholeException("the receiver's SHA-256 " + theirSha + " differs from ours " + sha);
            pipe.close();
            report(Stage.DONE, size, size, pipe.description());
            return new Result().file(path.toString()).bytes(size).connection(pipe.description()).via(pipe.via())
                .attempts(connector.race().summary());
        } finally {
            if (zip != null) Files.deleteIfExists(zip);
        }
    }

    Result sendText() throws Exception {
        channel.send(obj("offer", obj("message", text)));
        while (true) {
            var m = channel.receive();
            peerError(m);
            var answer = sub(m, "answer");
            if (answer == null) continue;
            if (!"ok".equals(str(answer, "message_ack"))) throw new WormholeException("the receiver did not accept the text: " + answer);
            report(Stage.DONE, text.length(), text.length(), "text");
            return new Result().text(text).bytes((long) text.getBytes(StandardCharsets.UTF_8).length).connection("mailbox");
        }
    }

    Hints awaitFileAck() throws Exception {
        var theirs = new Hints();
        while (true) {
            var m = channel.receive();
            peerError(m);
            if (sub(m, "transit") != null) theirs.addTheirs(sub(m, "transit"));
            var answer = sub(m, "answer");
            if (answer == null) continue;
            if (!"ok".equals(str(answer, "file_ack"))) throw new WormholeException("the receiver declined: " + answer);
            return theirs;
        }
    }

    String stream(RecordPipe pipe, Path payload, long size) throws IOException {
        var sha = sha256();
        var buf = new byte[RECORD];
        long done = 0;
        report(Stage.TRANSFERRING, 0, size, pipe.description());
        try (var in = Files.newInputStream(payload)) {
            while (done < size) {
                var n = in.readNBytes(buf, 0, (int) Math.min(buf.length, size - done));
                if (n <= 0) throw new WormholeException(payload + " shrank while it was being sent");
                sha.update(buf, 0, n);
                pipe.write(buf, 0, n);
                done += n;
                report(Stage.TRANSFERRING, done, size, pipe.description());
            }
        }
        pipe.flush();
        return HexFormat.of().formatHex(sha.digest());
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
