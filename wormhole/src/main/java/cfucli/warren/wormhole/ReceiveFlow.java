package cfucli.warren.wormhole;

import module java.base;
import cfucli.warren.wormhole.json.Json;
import cfucli.warren.wormhole.session.Codes;
import cfucli.warren.wormhole.transit.*;

import static cfucli.warren.wormhole.json.Json.*;

/** The receiving side: claim the code, accept the offer, stream into {@code name.part}, answer with our hash. */
final class ReceiveFlow extends Flow {
    final Path dir;

    ReceiveFlow(WormholeConfig cfg, Path dir, Consumer<Progress> listener) {
        super(cfg, listener);
        this.dir = dir;
    }

    Transfer start(String code) throws WormholeException {
        nameplate = Codes.nameplate(code.trim());
        transfer = new Transfer(code.trim());
        return transfer.start(() -> run(this::receive));
    }

    String mode() { return "receive"; }

    Result receive() throws Exception {
        transfer.track(openMailbox());
        mailbox.claimAndOpen(nameplate);
        keyExchange(transfer.code());
        var peer = channel.peerVersions();
        if (dilated(peer)) return new DilatedReceive(this, dir, V2.resumable(peer)).run();
        var theirs = new Hints();
        while (true) {
            var m = channel.receive();
            peerError(m);
            if (sub(m, "transit") != null) theirs.addTheirs(sub(m, "transit"));
            var offer = sub(m, "offer");
            if (offer == null) continue;
            if (offer.get("message") instanceof String text) {
                channel.send(obj("answer", obj("message_ack", "ok")));
                report(Stage.DONE, text.length(), text.length(), "text");
                return new Result().text(text).bytes((long) text.getBytes(StandardCharsets.UTF_8).length).connection("mailbox");
            }
            if (sub(offer, "file") != null) return receiveFile(sub(offer, "file"), theirs, false);
            if (sub(offer, "directory") != null) return receiveFile(sub(offer, "directory"), theirs, true);
            channel.send(obj("error", "warren cannot accept this offer"));
            throw new WormholeException("unsupported offer: " + offer.keySet());
        }
    }

    Result receiveFile(Map<String, Object> offer, Hints theirs, boolean directory) throws Exception {
        if (directory && !"zipfile/deflated".equals(str(offer, "mode")))
            return refuse("unsupported directory mode " + str(offer, "mode"));
        var name = FileNames.safe(str(offer, directory ? "dirname" : "filename"));
        var size = num(offer, directory ? "zipsize" : "filesize", -1);
        if (size < 0) return refuse("offer without a size");
        Files.createDirectories(dir);
        var need = directory ? size + num(offer, "numbytes", 0) : size;
        if (dir.toFile().getUsableSpace() < need) return refuse("not enough free disk space for " + need + " bytes");
        var target = FileNames.unique(dir, name);
        var part = FileNames.unique(dir, name + ".part");
        var connector = connector(false);
        channel.send(transitMessage(connector));
        channel.send(obj("answer", obj("file_ack", "ok")));
        Thread.ofVirtual().start(() -> mailbox.close("happy"));
        var pipe = connect(connector, theirs);
        try {
            var sha = stream(pipe, part, size);
            report(Stage.VERIFYING, size, size, pipe.description());
            var ack = Json.write(ack(sha)).getBytes(StandardCharsets.UTF_8);
            pipe.write(ack, 0, ack.length);
            pipe.flush();
            pipe.close();
            if (directory) Zips.unzip(part, target);
            else Files.move(part, target);
            report(Stage.DONE, size, size, pipe.description());
            return new Result().file(target.toString()).bytes(size).connection(pipe.description()).via(pipe.via())
                .attempts(connector.race().summary());
        } finally {
            Files.deleteIfExists(part);
        }
    }

    Result refuse(String why) throws WormholeException {
        channel.send(obj("error", why));
        throw new WormholeException("refused the offer: " + why);
    }

    String stream(RecordPipe pipe, Path part, long size) throws IOException {
        var sha = SendFlow.sha256();
        long done = 0;
        report(Stage.TRANSFERRING, 0, size, pipe.description());
        try (var out = new BufferedOutputStream(Files.newOutputStream(part, StandardOpenOption.CREATE_NEW), 1 << 18)) {
            while (done < size) {
                var rec = pipe.read();
                if (done + rec.length > size) throw new WormholeException("the sender sent more than the " + size + " bytes it offered");
                sha.update(rec);
                out.write(rec);
                done += rec.length;
                report(Stage.TRANSFERRING, done, size, pipe.description());
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }
}
