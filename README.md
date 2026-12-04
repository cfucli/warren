# warren

A warren is a network of burrows: many tunnels, several ways in, and it survives one of them being blocked. This library connects two computers the same way: directly when it can, through a hole punched in both NATs when it must, and through a relay only as the last resort, and it rebuilds the connection when the network drops.

At its core is a [magic-wormhole](https://github.com/magic-wormhole/magic-wormhole) compatible implementation in plain Java: send a file, a directory or a short text to another computer with a code like `7-crossover-clockwork`. It speaks the same protocols as the official clients, so either end can be this library, the Python `wormhole`, [wormhole-william](https://github.com/psanford/wormhole-william) (Go) or [magic-wormhole.rs](https://github.com/magic-wormhole/magic-wormhole.rs). Between two ends of this library, a transfer runs over a **dilated** wormhole: a connection that rebuilds itself when the network drops and carries on where it stopped, and that resumes from a partial file after a restart.

warren is an independent implementation with extensions. It is not the official magic-wormhole project and is not endorsed by it; the extensions are used only when both ends are warren, so an official client always sees standard magic-wormhole.

Java 25. Dependencies: Bouncy Castle (`bcprov-jdk18on`: XSalsa20, Poly1305, X25519, BLAKE2), DataHelper (`@Data` for the small result types), Kwik (`tech.kwik:kwik` 0.12.4, QUIC, LGPL-3.0, unmodified, in its own jar) and picocli for the command line. No native code.

## Modules

- `cfucli-warren-p2p` (package `cfucli.warren.p2p`): ways to reach a peer, with no knowledge of magic-wormhole: local addresses, STUN, QUIC (Kwik) with hole punching, port mapping (PCP, NAT-PMP, UPnP), WebSocket pipes for relays, and the record of which path each connection took.
- `cfucli-warren-wormhole` (package `cfucli.warren.wormhole`): the mailbox, SPAKE2, classic transit, dilation, the dilated file transfer and resume.
- `cfucli-warren-cli` (package `cfucli.warren.cli`): `warren send` and `warren receive`.

```xml
<dependency>
    <groupId>io.github.cfucli</groupId>
    <artifactId>cfucli-warren-wormhole</artifactId>
    <version>0.1-SNAPSHOT</version>
</dependency>
```

## Command line

```
mvn -q install
java -jar cli/target/cfucli-warren-cli-0.1-SNAPSHOT.jar send big.iso        # prints the code
java -jar cli/target/cfucli-warren-cli-0.1-SNAPSHOT.jar receive 7-crossover-clockwork -o downloads
```

`send --text "..."` sends a text; `--mailbox`, `--relay`, `--no-direct`, `--no-relay` and `--no-dilation` change how it connects. The code is printed on stdout, progress on stderr. Either end can be an official client (`wormhole receive 7-crossover-clockwork`). The jar needs the `lib` folder beside it.

## Use from Java

```java
var wormhole = new Wormhole();                       // public servers, see WormholeConfig

var out = wormhole.send(Path.of("big.iso"), p -> System.out.println(p.stage() + " " + p.done()));
System.out.println("code: " + out.code());           // returns as soon as the code is known
out.await();                                         // throws WormholeException if it failed

var in = wormhole.receive("7-crossover-clockwork", Path.of("downloads"), null);
Result r = in.await();                               // r.path() is the file, or r.text() for a text
```

- `send(Path, Consumer<Progress>)`: a file or a directory. `sendText(String, ...)` for text.
- `receive(String code, Path dir, Consumer<Progress>)`: takes whatever is offered. A file lands in `dir` under the offered name, made safe (no path parts, no reserved names) and never overwriting: `name (1).ext` if it exists.
- `Transfer.cancel()` stops a running transfer on both ends; `Transfer.future()` for async use.
- `Progress`: `stage` (WAITING_FOR_PEER, KEY_ESTABLISHED, CONNECTING, TRANSFERRING, VERIFYING, DONE), `done`, `total`, `detail` (the connection in use, the verifier, reconnects, "resuming at N bytes").
- `WrongCodeException` when the peer's messages do not decrypt (mistyped code, or someone guessing).
- `WormholeConfig`: `mailboxUrl` (default `wss://relay.magic-wormhole.io/v1`, the Python client's default since 0.25; `ws://relay.magic-wormhole.io:4000/v1`, which Go and Rust use, is the same mailbox), `transitRelay` (default `tcp:transit.magic-wormhole.io:4001`), `appId` (default `lothar.com/wormhole/text-or-file-xfer`, the one the official clients use), `codeWords`, `direct` / `relay` (switch either connection kind off), `relayDelayMillis`, `connectTimeoutSeconds`, `mailboxReconnectSeconds` (default 600; 0 turns reconnecting off), `dilation` (default on), `quic` (default on: QUIC with hole punching between two warren ends), `stunServers` (default `stun.cloudflare.com:3478,stun.l.google.com:19302`), `quicDelayMillis` (default 500: how long QUIC waits when direct TCP is also possible), `quicRelayDelayMillis` (default 3000: the relay's wait when both ends punch), `portMapping` (default on: UPnP, NAT-PMP, PCP), `tcpPunch` (default on) and `tcpStunServers`, `wsRelay` (a `ws://` or `wss://` transit relay, relay-v2).
- `Result`: besides the file or text, `connection` (how the last connection was made, in words), `route` and `transport`, and `attempts` (every connection tried in every generation and what became of it).

Files of any size stream through a fixed buffer; nothing holds a whole file in memory (the 1 GiB runs below used `-Xmx64m`).

## How a transfer goes

Both ends say in their `version` message what they can do. If both offer dilation (`can-dilate: ["ged"]`) and the dilated file transfer (`app_versions.transfer-v2`), the file goes over dilation (below). Otherwise, which is the case with every official client today, it goes the classic way: a transit connection and one encrypted stream, as in file-transfer protocol v1. Nothing has to be configured either way.

## What it implements

- Mailbox (rendezvous) client protocol v1 over `java.net.http.WebSocket`: bind, allocate, claim, open, add, release, close with mood. A ping every 30 s keeps the connection alive through NAT (dead after 70 s without an answer). If the connection drops once the mailbox is open, it reconnects with a growing delay (1 s, times 1.5, at most 60 s) as the Python client does: same side, claim and open again, and our messages the server has not yet echoed back are sent again. A still-claimed nameplate is released before closing (the server fails the last side's close otherwise).
- SPAKE2 exactly as python-spake2 0.9 does it (symmetric mode, Ed25519 group, its own hash-to-scalar and hash-to-point), checked against vectors recorded from the Python implementation.
- Key derivation (HKDF-SHA256 phase keys, verifier, transit key, dilation key) and NaCl secretbox messages.
- Classic file transfer (protocol v1): text, file and `zipfile/deflated` directory offers, answers and errors, over Transit: both ends listen and dial, direct hints (all non-loopback addresses, IPv4 and IPv6) first, the relay after `relayDelayMillis`, encrypted records with counter nonces, the final SHA-256 ack.
- **Dilation, version "ged"**, compatible with the Python implementation (the only other one): Noise `NNpsk0_25519_ChaChaPoly_BLAKE2s` keyed by the dilation key (checked against the cacophony test vector), prologues, Leader/Follower roles, connection hints and generations through `dilate-N` mailbox messages, frames split at the Noise limits, PING/PONG keepalive (the Leader drops a silent connection after 60 s), OPEN/DATA/CLOSE/ACK records, an outbound queue of unacknowledged records (bounded at 16 MiB, re-sent in order on every new connection) and subchannels by subprotocol name. When the connection breaks, the Leader asks for a new generation and the transfer carries on over it.
- **Dilated file transfer ("transfer-v2")**, after the draft in [magic-wormhole-protocols PR 23](https://github.com/magic-wormhole/magic-wormhole-protocols/pull/23): one subchannel per offer, msgpack messages with a kind byte (FileOffer, DirectoryOffer, OfferAccept, OfferReject, data, FileAcknowledge), data records of at most 65,510 bytes, a 32-byte BLAKE2b of each file acknowledged by both sides. Directories are sent file by file, not as a zip. No other client implements this draft yet, so it is used only between two ends of this library.
- **Resume after a restart** (our feature `resume-v1`, declared through the draft's `features` mechanism, following what Syncthing does with its temporary files): the receiver writes `~warren~<name>.part` beside the destination, `~warren~<name>.part.json` with the file's name, size and timestamp, and `~warren~<name>.part.hashes`, the SHA-256 of every completed 1 MiB chunk. When the same file is offered again, under a new code, the receiver rehashes the part file and trusts every chunk from the start that still matches (as a BitTorrent client rechecks its pieces: a killed process loses at most the chunk in progress, a torn write after a power cut is caught), then answers with that length and the SHA-256 of the prefix; the sender compares it with its own file and continues from there (kind 7, ResumeFrom), or from the start if anything differs. The whole-file BLAKE2b still covers every byte.

## How two warren ends reach each other

Every way in is tried at once, as Syncthing does, and the first to complete dilation's handshake wins; each attempt is recorded (`Result.attempts`, the CLI's `-v`) as won, upgraded, worked but lost, failed with the reason, or abandoned, with its time and its route: LAN, DIRECT (a public IPv4 or IPv6 address), MAPPED (a port opened on the router), PUNCHED, or RELAY.

- **Direct TCP** to every address of the other machine, IPv4 and IPv6, both directions.
- **Port mapping** on the router, by PCP, NAT-PMP or UPnP IGD, for the TCP listener (one more `direct-tcp-v1` hint, usable by any magic-wormhole peer) and for the QUIC server port. Mappings are removed when the connection ends.
- **QUIC with hole punching** (Kwik 0.12.4, LGPL-3.0, used unmodified), only when both ends list `warren-quic-v1` in `dilation-abilities`. Candidates go out of band, as ICE does, in `connection-hints` of type `warren-quic-v1`: each end opens a QUIC server port and a client port, learns both through public STUN servers (two of them also tell whether the NAT maps per destination), and then dials the other's servers while sending STUN binding requests to the other's clients, so both directions are tried at once. The QUIC stream is only a pipe: dilation's own Noise handshake runs inside it and authenticates the peer, so the QUIC certificate is a throwaway self-signed one. QUIC waits 500 ms when direct TCP is possible too, because TCP is several times faster here. The in-band frames of draft-seemann-quic-nat-traversal are not used: they move a QUIC connection that already runs through a UDP relay, and our relays carry TCP and WebSockets.
- **TCP hole punching**, only when both ends list `warren-tcp-punch-v1`: a connection to a STUN server that answers over TCP (`tcpStunServers`, default `stun.nextcloud.com:443`; Cloudflare's and Google's answer only UDP) stays open so the router keeps the mapping; the mapping goes out as a `warren-tcp-punch-v1` hint, and each end keeps connecting to the other's from that same port for 15 s while listening on it (TCP simultaneous open). Sharing the port needs SO_REUSEPORT on Linux and, in Java on Windows, `-Dsun.net.useExclusiveBind=false` before the first socket (the CLI sets it; an application sets it in its launcher). Measured so far it has not connected anywhere QUIC punching did not; it is there for networks that pass TCP but throttle or block UDP.
- **Birthday punching** for the case plain punching cannot solve, one NAT symmetric (a new port per destination, as on mobile networks) and the other not: QUIC candidates carry their NAT's mapping (`independent` or `symmetric`, from two STUN answers); the symmetric side opens 256 UDP sockets aimed at the other's server port, the other side probes the symmetric side's address from that port, first near the ports its NAT showed, then at random, about 100 a second for up to 20 s; the first probe that lands opens both NATs for one pair of ports, and that socket dials QUIC. As Tailscale does it. Attempts made this way are labelled `(birthday)`.
- **Relays** last: the TCP transit relay (relay-v1) and WebSocket relays (relay-v2, as a Cloudflare Worker can serve them), after 2 s, or 3 s when both ends punch, or at once when nothing else is possible.
- **Better path**: when a relay wins and the peer lists `warren-upgrade-v1`, the other attempts carry on for 30 s; the first to complete replaces the relay in the middle of a transfer (the Leader's KCM on it is the signal; unacknowledged records are sent again, duplicates dropped by sequence number).

Official clients see none of the extensions: unknown ability and hint types are ignored by them.

## What it does not

- Tor and onion hints. Tor hides the two addresses from each other and from the servers, but needs a Tor daemon and is far slower.
- Two symmetric NATs against each other: they fall back to the relay.
- Journal mode (a client that exits between messages and continues later). Resume across a restart is done instead at the file level, as above; meeting again needs a new code, which an application such as cfucli can pass over its own channel.
- Resume of a directory transfer (files arrive whole or are sent again), and compression.
- Code completion (`list`), QR codes.
- Constant-time arithmetic: the Ed25519 math uses `BigInteger`, like python-spake2 does; the scalars are per transfer.

Interop notes: with a non-default `appId`, the transit key follows Go and Rust (appid + `/transit-key`); the Python client always uses the default appid there. Socket loops run on platform threads: on Windows a virtual thread blocked in a large socket write can miss its wake-up (JDK-8334574, still open), which stalled a dilated connection here about one run in three until the change.

## Tests

`mvn test` runs the offline unit tests: SPAKE2 against the Python vectors, the NaCl secretbox test vector, HKDF (RFC 5869), Noise against the cacophony vector, dilation record encoding and frame splitting, msgpack, JSON, codes and file-name sanitising; in p2p, route classification and race outcomes, a QUIC stream on loopback (16 to 64 MiB both ways), PCP, the NAT-PMP fallback and UPnP's SOAP calls against fake gateways, and `PunchTest`: two QUIC rendezvous, each behind its own simulated NAT (`SimNat`: endpoint-independent or symmetric mapping; endpoint-independent, address-dependent or address-and-port-dependent filtering; a STUN server on loopback), in seven combinations, each expected to meet or not as NAT theory says.

p2p's test jar also has `MapProbe discover|map` (what the router here supports), `KwikBaselineProbe` (plain Kwik throughput), `TcpPunchFeasibility` and `TcpPunchProbe`.

The network probes are main methods in the wormhole module's test sources, run against the real public servers:

```
mvn -q install
cd wormhole
mvn -q dependency:build-classpath -Dmdep.outputFile=target/cp.txt
java -cp "target/classes;target/test-classes;<contents of target/cp.txt>" cfucli.warren.wormhole.probe.Probe <command>
# or: mvn -q exec:java -Dexec.args="<command>"
```

- `Probe gen <file> <MiB>`, `Probe sha256 <file>`.
- `Probe self <file> <dir>`: send and receive in one process (dilated), compare SHA-256, print the throughput.
- `Probe send <file|dir> [--code-file f] [--mailbox url]`, `Probe send-text <text>`, `Probe receive <code> <dir>`: one side, to pair with another process or an official client (which makes it classic).
- `Probe cancel <file> <dir> <ms>`, `Probe reconnect <file> <dir> <ms>` (cut the sender's mailbox connection through a local proxy while it waits), `--relay-only`, `--direct-only`, `--no-quic`, `--quic-only`.
- `ResilienceProbe relay-drop <file> <dir> <ms>...`: both ends forced through a transit relay on localhost that cuts every connection at the given times. `ResilienceProbe ws-relay <file> <dir> <ms>...`: the same through a WebSocket relay (relay-v2). `ResilienceProbe resume <file> <dir> <ms>`: cancel both ends after `ms`, then send again with a new code.
- `NatProbe [--relay-first] <file> <dir> <natA> <natB>`: a whole dilated transfer with each end behind a simulated NAT (`none`, `cone`, `addr`, `port`, `sym`) and TCP off, so only punched QUIC can carry it; `--relay-first` adds a local relay that wins at once, so QUIC has to take over from it.
- `DilateProbe echo-server [code]`, `DilateProbe echo-client <code> [--drop-after N]`: dilation against any peer, with an optional deliberate connection drop. The matching Python peer is `wormhole/src/test/python/dilation_peer.py`, run with `uv run --python 3.13 --with "magic-wormhole[dilate]==0.25.0" python dilation_peer.py echo-server` (or `echo-client CODE`).

Peers used: wormhole-william v1.0.8 (`wormhole-william-windows-amd64.exe` from its GitHub release; no checksum is published, SHA-256 of the downloaded file `3070dfb895630fc01b4deabeffc3574681bb63f1dbd82f959aa663a6e09891fe`) and a build of its source at f765b96; magic-wormhole.rs CLI 0.8.1 (`magic-wormhole-cli-x86_64-pc-windows-gnu.tgz`, SHA-256 `67898966c1d88778f04ab77b6bdedc98ec35de0b11c5410e32b85aaa47b08c66` as published); magic-wormhole 0.25.0 from PyPI, locally through `uv` and on a Google Colab runtime.

## Measured (2026-12-03, one Windows machine, public servers, home internet)

Both peers on the same machine unless said otherwise, so "direct" measures CPU and "relay" goes out to transit.magic-wormhole.io and back. Times include several mailbox round trips (about 4 s of the small transfers; more when the mailbox round trip was 1.5 s later in the day).

Classic protocol, against the official clients (SHA-256 equal every time):

- wormhole-william, 5 MiB both ways, direct and relay; 1 GiB both ways direct (24.5 s and 33.2 s, of which 19 s and 29 s data).
- magic-wormhole.rs 0.8.1, 5 MiB both ways, direct.
- Python CLI 0.25.0, 5 MiB both ways; and across the internet from a Colab runtime, 20 MiB each way through the relay (14.0 s and 33.3 s).
- A sender on `wss://relay.magic-wormhole.io/v1` and a receiver on `ws://relay.magic-wormhole.io:4000/v1` meet: the same mailbox.
- Text and directories both ways, a wrong code (`WrongCodeException` on both ends), cancel mid-transfer, a mailbox connection cut for 8 s while waiting (reconnected on the 4th attempt): as expected.

Dilation against the Python implementation (`dilation_peer.py`, magic-wormhole 0.25.0):

- Echo of messages of 1 B to 2 MB (some larger than one Noise message) in both directions, Java as Leader and as Follower: 8 of 8 and 4 of 4 runs correct.
- With the connection dropped on purpose mid-exchange by either side, in both roles: a new generation within about a second, every echo correct, nothing lost or repeated.

Dilated file transfer between two ends of this library:

- 5 MiB in 5.0 s; 1 GiB with `-Xmx64m` in 32.2 s (27 s data), SHA-256 equal.
- 1 GiB through a local relay that cut every connection twice during the transfer: generations 2 and 3 were built within 0.3 s of each cut, the transfer finished in 26 s without starting over, SHA-256 equal.
- 1 GiB cancelled on both ends after 6 s (273,238,039 bytes written), then sent again with a new code: resumed at 272,629,760 bytes (260 whole chunks of 1 MiB), finished, SHA-256 equal, the partial files removed.

The throughput ceiling is the pure-Java XSalsa20-Poly1305 of Bouncy Castle for the classic path and ChaCha20-Poly1305 plus BLAKE2b for the dilated one.

Hole punching, simulated NATs (`NatProbe`, 5 MiB, public mailbox, TCP off): cone/cone, address-restricted/port-restricted, symmetric/cone and symmetric/address-restricted all connect, about a second after dilation starts, route PUNCHED; port-restricted/symmetric, symmetric/port-restricted and symmetric/symmetric do not, as NAT theory says. With a local relay that wins at once (`--relay-first`), punched QUIC took over from it 1.7 s later in the middle of a 1 GiB transfer, SHA-256 equal.

Across the internet, this machine (home broadband, NAT with endpoint-independent mapping) and a Colab runtime (Google's NAT, the same kind), RTT about 300 ms, the `warren` CLI at both ends:

- QUIC punched through both NATs in 4 of 4 runs, in about 2 s, both directions of the punch working; with every method on it won before the relay. Over TCP these two can only meet through the relay (each side offers only private addresses).
- From here to Colab, punched QUIC beat the relay (5 MiB in 12 s against 22 s). From Colab to here it was far slower than TCP through the relay (20 MiB in 186 s against 16 s): no packet was lost, but the round trip grew from 300 ms to over a second, so UDP on that path is throttled to about 1 Mbit/s while TCP is not.
- Kwik itself moves 7 to 8 MiB/s on loopback here (dilation over TCP: about 38 MiB/s), which is why direct TCP is preferred when both work.

A laptop on a mobile hotspot (the carrier's NAT symmetric) against this machine (home router, endpoint-independent mapping but address-and-port filtering): plain punching failed in two runs; with birthday punching, QUIC connected in 4 of 4 tests in 3 to 6 s, and with every method on it either won before the relay or replaced it in the middle of the transfer. TCP punching and direct TCP did not connect there; the relay always did.

WebSocket relay (local, relay-v2): 1 GiB with every WebSocket cut twice, each cut rebuilt within 0.6 s (33 ms once relays are dialled at once when nothing else is possible), SHA-256 equal.

## Licence

Apache 2.0.
