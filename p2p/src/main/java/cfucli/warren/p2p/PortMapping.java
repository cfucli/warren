package cfucli.warren.p2p;

import module java.base;
import datapotter.datahelper.Data;

/** A port opened on the router in front of us: how (pcp, nat-pmp, upnp), for which protocol, and the outside address. */
@Data
public final class PortMapping extends PortMapping_A {
    String method;
    String protocol;
    String gateway;
    Integer internalPort;
    String externalHost;
    Integer externalPort;
    Integer lifetimeSeconds;

    public InetSocketAddress external() { return new InetSocketAddress(InetAddress.ofLiteral(externalHost), externalPort); }

    public String describe() {
        return method + " " + protocol + " " + new HostPort(externalHost, externalPort) + " -> :" + internalPort + " (" + lifetimeSeconds + " s, via " + gateway + ")";
    }
}
