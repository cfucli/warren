package cfucli.warren.wormhole.session;

import module java.base;
import cfucli.warren.wormhole.WormholeException;

/**
 * What a {@link Channel} needs from the mailbox: our side, sending a phase, and the peer's messages in arrival order.
 * The public mailbox server is one; an application with its own authenticated path between the two ends (cfucli's
 * session streams) can be another, so its peers meet without a mailbox server or a code.
 */
public interface Postbox {

    String side();

    /** Delivers {@code body} under {@code phase}; a phase is sent at most once per side. */
    void add(String phase, byte[] body) throws WormholeException;

    /** The peer's next message as {@code {"side", "phase", "body"}} (body in hex); blocks until one arrives. Never our own. */
    Map<String, Object> next() throws WormholeException, InterruptedException;
}
