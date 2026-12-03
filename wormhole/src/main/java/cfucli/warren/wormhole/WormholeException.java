package cfucli.warren.wormhole;

import java.io.IOException;

public class WormholeException extends IOException {
    public WormholeException(String message) { super(message); }
    public WormholeException(String message, Throwable cause) { super(message, cause); }
}
