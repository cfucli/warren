package cfucli.warren.p2p;

/** How the two ends reached each other: on one network, straight to a public address, through a port mapping, through a punched hole, or through a relay. */
public enum Route { LAN, DIRECT, MAPPED, PUNCHED, RELAY }
