"""Reference peer for the dilation probes, using the official Python magic-wormhole library.

    uv run --python 3.13 --with magic-wormhole==0.25.0 python dilation_peer.py echo-server [CODE]
    uv run --python 3.13 --with magic-wormhole==0.25.0 python dilation_peer.py echo-client CODE

echo-server: allocates a code (or uses CODE), dilates, echoes every message on subchannels named "echo",
exits when the first one closes. echo-client: opens an "echo" subchannel, sends messages of several sizes
(some larger than one Noise message), checks each echo, closes.
"""
import hashlib
import os
import sys

from twisted.internet import defer, protocol
from twisted.internet.task import react, deferLater

import wormhole

APPID = "lothar.com/wormhole/text-or-file-xfer"
MAILBOX = "ws://relay.magic-wormhole.io:4000/v1"
TRANSIT = "tcp:transit.magic-wormhole.io:4001"
SIZES = [1, 1000, 65509, 65520, 70000, 300000, 2000000]


def log(*args):
    print(*args, flush=True)


class Echo(protocol.Protocol):
    def __init__(self, done):
        self.done = done
        self.count = 0

    def dataReceived(self, data):
        self.count += 1
        self.transport.write(data)

    def connectionLost(self, reason=None):
        log("ECHO-SERVER closed after", self.count, "messages")
        if not self.done.called:
            self.done.callback(None)


class Client(protocol.Protocol):
    def __init__(self, done):
        self.done = done
        self.expected = []

    def connectionMade(self):
        for i, size in enumerate(SIZES):
            msg = bytes((i * 7 + j) % 251 for j in range(size))
            self.expected.append(hashlib.sha256(msg).hexdigest())
            self.transport.write(msg)

    def dataReceived(self, data):
        want = self.expected.pop(0)
        ok = hashlib.sha256(data).hexdigest() == want
        log("ECHO-CLIENT got", len(data), "bytes", "ok" if ok else "MISMATCH")
        if not ok:
            self.done.errback(Exception("echo mismatch"))
        elif not self.expected:
            self.transport.loseConnection()

    def connectionLost(self, reason=None):
        log("ECHO-CLIENT subchannel closed")
        if not self.done.called:
            self.done.callback(None)


@defer.inlineCallbacks
def main(reactor, mode, code=None):
    w = wormhole.create(APPID, MAILBOX, reactor, dilation=True)
    if os.environ.get("PEER_TRACE"):
        w.debug_set_trace("py", which="B N M S O K SK R RC L C T", file=sys.stdout)
    if code is None:
        w.allocate_code()
        code = yield w.get_code()
        log("CODE", code)
    else:
        w.set_code(code)
    versions = yield w.get_versions()
    log("PEER app_versions", versions)
    dw = w.dilate(transit_relay_location=TRANSIT)
    done = defer.Deferred()
    if mode == "echo-server":
        yield dw.listener_for("echo").listen(protocol.Factory.forProtocol(lambda: Echo(done)))
        yield dw.when_dilated()
        log("DILATED")
    else:
        yield dw.when_dilated()
        log("DILATED")
        yield dw.connector_for("echo").connect(protocol.Factory.forProtocol(lambda: Client(done)))
    yield done
    yield deferLater(reactor, float(os.environ.get("PEER_CLOSE_DELAY", "2")), lambda: None)
    log("closing the wormhole")
    yield w.close()
    log("DONE")


def trace_flow_control():
    """With PEER_DEBUG=1: log when the Python side pauses or resumes reading its dilated connection."""
    from wormhole._dilation import connection, inbound
    for cls, names in ((connection.DilatedConnectionProtocol, ("pauseProducing", "resumeProducing", "dataReceived")),
                       (inbound.Inbound, ("subchannel_pauseProducing", "subchannel_resumeProducing"))):
        for name in names:
            original = getattr(cls, name, None)
            if original is None:
                continue

            def wrapper(self, *args, _original=original, _name=name):
                if _name == "dataReceived":
                    log("PEER-DEBUG", _name, len(args[0]))
                else:
                    log("PEER-DEBUG", cls.__name__, _name)
                return _original(self, *args)
            setattr(cls, name, wrapper)


if __name__ == "__main__":
    import os
    if os.environ.get("PEER_REACTOR") == "iocp":
        from twisted.internet import iocpreactor
        iocpreactor.install()
    if os.environ.get("PEER_DEBUG"):
        trace_flow_control()
    react(main, sys.argv[1:])
