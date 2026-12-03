# cfucli-wormhole

[magic-wormhole](https://github.com/magic-wormhole/magic-wormhole) in plain Java: send a file, a directory or a short text to another computer with a code like `7-crossover-clockwork`. It speaks the same protocol as the official clients, so either end can be this library, the Python `wormhole`, [wormhole-william](https://github.com/psanford/wormhole-william) (Go) or [magic-wormhole.rs](https://github.com/magic-wormhole/magic-wormhole.rs).

Java 25. Dependencies: Bouncy Castle (`bcprov-jdk18on`, for XSalsa20 and Poly1305, which the JDK lacks) and DataHelper (`@Data` for the small result types). No native code.

```xml
<dependency>
    <groupId>io.github.cfucli</groupId>
    <artifactId>cfucli-wormhole</artifactId>
    <version>0.1-SNAPSHOT</version>
</dependency>
```

## Use

```java
var wormhole = new Wormhole();                       // public servers, see WormholeConfig

var out = wormhole.send(Path.of("big.iso"), p -> System.out.println(p.stage() + " " + p.done()));
System.out.println("code: " + out.code());           // returns as soon as the code is known
out.await();                                         // throws WormholeException if it failed

var in = wormhole.receive("7-crossover-clockwork", Path.of("downloads"), null);
Result r = in.await();                               // r.path() is the file, or r.text() for a text
```

- `send(Path, Consumer<Progress>)`: a file, or a directory (sent as a zip, as the official clients do). `sendText(String, ...)` for text.
- `receive(String code, Path dir, Consumer<Progress>)`: takes whatever is offered. A file lands in `dir` under the offered name, made safe (no path parts, no reserved names) and never overwriting: `name (1).ext` if it exists. Data goes to `name.part` first and is renamed when complete; a directory is unzipped into `dir/<dirname>`.
- `Transfer.cancel()` stops a running transfer on both ends; `Transfer.future()` for async use.
- `Progress`: `stage` (WAITING_FOR_PEER, KEY_ESTABLISHED, CONNECTING, TRANSFERRING, VERIFYING, DONE), `done`, `total`, `detail` (the connection used, the verifier).
- `WrongCodeException` when the peer's messages do not decrypt (mistyped code, or someone guessing).
- `WormholeConfig`: `mailboxUrl` (default `ws://relay.magic-wormhole.io:4000/v1`), `transitRelay` (default `tcp:transit.magic-wormhole.io:4001`), `appId` (default `lothar.com/wormhole/text-or-file-xfer`, the one the official clients use), `codeWords`, `direct` / `relay` (switch either connection kind off), `relayDelayMillis`, `connectTimeoutSeconds`, `mailboxReconnectSeconds` (how long to keep trying after the mailbox connection drops, default 600; 0 turns reconnecting off).

Files of any size stream through a fixed buffer; nothing holds a whole file in memory (the 1 GiB runs below used `-Xmx64m`).

## What it implements

- Mailbox (rendezvous) client protocol v1 over `java.net.http.WebSocket`: bind, allocate, claim, open, add, release, close with mood. A ping every 30 s keeps the connection alive through NAT (dead after 70 s without an answer). If the connection drops once the mailbox is open, it reconnects with a growing delay (1 s, times 1.5, at most 60 s) as the Python client does: same side, claim and open again, and our messages the server has not yet echoed back are sent again (the peer ignores duplicates by phase).
- SPAKE2 exactly as python-spake2 0.9 does it (symmetric mode, Ed25519 group, its own hash-to-scalar and hash-to-point), checked against vectors recorded from the Python implementation.
- Key derivation (HKDF-SHA256 phase keys, verifier, transit key) and NaCl secretbox messages.
- File-transfer protocol v1: text, file and `zipfile/deflated` directory offers, answers and errors.
- Transit: both ends listen and dial, direct hints (all non-loopback addresses, IPv4 and IPv6) first, the relay (`please relay ... for side ...`) after `relayDelayMillis`, the sender picks the first handshake to finish; encrypted records with counter nonces; the final SHA-256 ack is checked.

## What it does not

- Dilation, transfer-v2, and the `can-dilate` capability. Every official client still sends files with transfer-v1, which this implements, so interop does not need it. What dilation would add is a connection that survives a network change mid-transfer and several transfers over one wormhole; the Python implementation of it is about 3,200 lines (Noise encryption, its own framing, reconnection), and the Rust client keeps it behind an experimental flag. Worth doing when a resumable multi-GB transfer is needed and the official clients default to it.
- Tor and onion hints, relay-v2 (WebSocket relays). Tor hides the two IP addresses from each other and from the servers, at the cost of a local Tor daemon and much slower transfers; relay-v2 is for browsers, which cannot open TCP sockets. Neither is something cfucli needs.
- Journal mode (a client that exits between messages and resumes later). A transfer that loses its mailbox connection for longer than `mailboxReconnectSeconds`, or its transit connection, fails and has to be started again.
- Code completion (`list`), QR codes, a CLI of its own.
- Constant-time arithmetic: the Ed25519 math uses `BigInteger`, like python-spake2 does; the scalars are per transfer.

Interop note: with a non-default `appId`, the transit key follows Go and Rust (appid + `/transit-key`); the Python client always uses the default appid there.

## Tests

`mvn test` runs the offline unit tests: SPAKE2 against the Python vectors, the NaCl secretbox test vector, HKDF (RFC 5869), JSON, codes and file-name sanitising.

The network probes are a main method in the test sources, `cfucli.wormhole.probe.Probe`, run against the real public servers:

```
mvn -q test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt
java -cp "target/classes;target/test-classes;<contents of target/cp.txt>" cfucli.wormhole.probe.Probe <command>
# or: mvn -q exec:java -Dexec.args="<command>"
```

- `gen <file> <MiB>`: a file of pseudo-random bytes. `sha256 <file>`.
- `self <file> <dir>`: send and receive in one process, compare SHA-256, print the throughput.
- `send <file|dir> [--code-file f]`, `send-text <text>`, `receive <code> <dir>`: one side, to pair with another process or an official client.
- `cancel <file> <dir> <ms>`: start a self transfer and cancel the sender after `ms`.
- `reconnect <file> <dir> <ms>`: cut the sender's mailbox connection for `ms` while it waits, then start the receiver.
- `--relay-only` (no direct hints, everything through the relay) and `--direct-only` (no relay).

For interop the peer was wormhole-william v1.0.8 (`wormhole-william-windows-amd64.exe` from its GitHub release; no checksum is published, SHA-256 of the downloaded file `3070dfb895630fc01b4deabeffc3574681bb63f1dbd82f959aa663a6e09891fe`, 14108160 bytes), plus a build of its current source (f765b96). `echo y | wormhole-william receive <code>` accepts the offer without a prompt. The Rust peer was the magic-wormhole.rs CLI 0.8.1 (`magic-wormhole-cli-x86_64-pc-windows-gnu.tgz`, SHA-256 `67898966c1d88778f04ab77b6bdedc98ec35de0b11c5410e32b85aaa47b08c66`, as published with the release); `wormhole-rs receive --noconfirm --out-dir <dir> <code>`.

## Measured (2026-12-03, one Windows machine, public servers, home internet)

Both peers on the same machine, so "direct" is loopback-like and measures CPU, and "relay" goes out to transit.magic-wormhole.io and back. Times include the mailbox round trips (about 4 s of the small transfers).

- self, 5 MiB: direct 4.5 s; relay-only 15.9 s.
- cfucli-wormhole to wormhole-william, 5 MiB: direct 6.3 s; relay 19.1 s. SHA-256 equal.
- wormhole-william to cfucli-wormhole, 5 MiB: direct 4.9 s; relay 23.3 s. SHA-256 equal.
- self, 1 GiB, `-Xmx64m`: 27.9 s (36.7 MiB/s with both ends' crypto in one process). SHA-256 equal.
- cfucli-wormhole to wormhole-william, 1 GiB: 24.5 s, of which 19 s data (about 54 MiB/s). SHA-256 equal.
- wormhole-william to cfucli-wormhole, 1 GiB: 33.2 s, of which 29 s data (about 35 MiB/s; the Go sender uses 16 KiB records). SHA-256 equal.
- magic-wormhole.rs 0.8.1 both ways, 5 MiB, direct: SHA-256 equal. The data moved in under a second; most of the 20 s was the Rust client's own start-up and its wait before answering the offer.
- Mailbox drop (`reconnect <file> <dir> <ms>`: the sender reaches the server through a local proxy that cuts the connection and refuses new ones for 8 s while the sender waits for its peer): the sender reconnected on its 4th attempt, the receiver arrived meanwhile, the transfer completed, SHA-256 equal.
- Text both ways, directories both ways, a wrong code (both ends report `WrongCodeException`), cancel mid-transfer (both ends stop, the `.part` file is removed): all as expected.

Across the internet, against the official Python client (magic-wormhole 0.25.0 on a Google Colab runtime in a US datacenter, the other end on a home connection behind NAT):

- Python to cfucli-wormhole, 20 MiB: 14.0 s (8 s data). The Colab side offered only its private address, so the transfer went through the relay after the 2 s delay. SHA-256 equal; the Python sender reported "Confirmation received".
- The same file back, cfucli-wormhole to Python, 20 MiB: 33.3 s (17 s data, limited by the home upload), through the relay. The returned copy's SHA-256 equals the original's on the Colab side.

The throughput ceiling is the pure-Java XSalsa20-Poly1305 of Bouncy Castle.

## Licence

Apache 2.0.
