package cfucli.warren.wormhole;

/** The peer's messages did not decrypt: the code was mistyped, or someone tried to guess it. */
public final class WrongCodeException extends WormholeException {
    public WrongCodeException() { super("the code is wrong (or someone tried to guess it): the messages did not decrypt"); }
}
