package cfucli.warren.p2p;

import module java.base;
import module java.net.http;

/**
 * UPnP Internet Gateway Device: finds the router's WANIPConnection (or WANPPPConnection) service with an SSDP search,
 * then adds, and later deletes, port mappings with SOAP calls, as Syncthing and BitTorrent clients do.
 */
final class Upnp {
    static final InetSocketAddress SSDP = new InetSocketAddress("239.255.255.250", 1900);
    static final Pattern LOCATION = Pattern.compile("(?im)^location:\\s*(\\S+)"),
        SERVICE = Pattern.compile("(?s)<service>(.*?)</service>"),
        TYPE = Pattern.compile("<serviceType>\\s*([^<]*WAN(?:IP|PPP)Connection:\\d)\\s*</serviceType>"),
        CONTROL = Pattern.compile("<controlURL>\\s*([^<]+?)\\s*</controlURL>"),
        EXTERNAL_IP = Pattern.compile("<NewExternalIPAddress>\\s*([^<]+?)\\s*</NewExternalIPAddress>");

    final URI control;
    final String serviceType;
    final InetAddress gateway;
    static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    Upnp(URI control, String serviceType) throws UnknownHostException {
        this.control = control;
        this.serviceType = serviceType;
        this.gateway = InetAddress.getByName(control.getHost());
    }

    /** The first gateway that answers the search within {@code wait}, or null. Searches from every private IPv4 address. */
    static Upnp discover(Duration wait) throws IOException, InterruptedException {
        var locations = new LinkedHashSet<String>();
        var sources = LocalAddresses.list().stream().map(InetAddress::ofLiteral).filter(a -> a instanceof Inet4Address && a.isSiteLocalAddress()).toList();
        try (var ex = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var src : sources) ex.submit(() -> { search(src, wait, locations); return null; });
        }
        for (var loc : locations) {
            var found = service(URI.create(loc));
            if (found != null) return found;
        }
        return null;
    }

    static void search(InetAddress source, Duration wait, Set<String> locations) throws IOException {
        try (var s = new DatagramSocket(new InetSocketAddress(source, 0))) {
            for (var st : List.of("urn:schemas-upnp-org:device:InternetGatewayDevice:1", "urn:schemas-upnp-org:service:WANIPConnection:1")) {
                var req = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: " + st + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII);
                s.send(new DatagramPacket(req, req.length, SSDP));
            }
            var deadline = System.nanoTime() + wait.toNanos();
            var buf = new byte[2048];
            while (System.nanoTime() < deadline) {
                s.setSoTimeout((int) Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
                try {
                    var p = new DatagramPacket(buf, buf.length);
                    s.receive(p);
                    var m = LOCATION.matcher(new String(buf, 0, p.getLength(), StandardCharsets.US_ASCII));
                    if (m.find()) locations.add(m.group(1));
                } catch (SocketTimeoutException e) {
                    break;
                }
            }
        }
    }

    static Upnp service(URI location) throws InterruptedException {
        try {
            var xml = http.send(HttpRequest.newBuilder(location).timeout(Duration.ofSeconds(3)).build(), HttpResponse.BodyHandlers.ofString()).body();
            var services = SERVICE.matcher(xml);
            while (services.find()) {
                var type = TYPE.matcher(services.group(1));
                var ctl = CONTROL.matcher(services.group(1));
                if (type.find() && ctl.find()) return new Upnp(location.resolve(ctl.group(1)), type.group(1));
            }
        } catch (IOException | IllegalArgumentException ignored) {}
        return null;
    }

    String externalIp() throws IOException, InterruptedException {
        var m = EXTERNAL_IP.matcher(soap("GetExternalIPAddress", ""));
        if (!m.find()) throw new IOException("no external address from the gateway");
        return m.group(1);
    }

    void add(boolean tcp, InetAddress internal, int port, int lease) throws IOException, InterruptedException {
        soap("AddPortMapping", "<NewRemoteHost></NewRemoteHost><NewExternalPort>" + port + "</NewExternalPort><NewProtocol>"
            + (tcp ? "TCP" : "UDP") + "</NewProtocol><NewInternalPort>" + port + "</NewInternalPort><NewInternalClient>"
            + internal.getHostAddress() + "</NewInternalClient><NewEnabled>1</NewEnabled><NewPortMappingDescription>warren"
            + "</NewPortMappingDescription><NewLeaseDuration>" + lease + "</NewLeaseDuration>");
    }

    void delete(boolean tcp, int port) throws IOException, InterruptedException {
        soap("DeletePortMapping", "<NewRemoteHost></NewRemoteHost><NewExternalPort>" + port + "</NewExternalPort><NewProtocol>"
            + (tcp ? "TCP" : "UDP") + "</NewProtocol>");
    }

    String soap(String action, String args) throws IOException, InterruptedException {
        var body = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
            + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:" + action + " xmlns:u=\"" + serviceType + "\">"
            + args + "</u:" + action + "></s:Body></s:Envelope>";
        var req = HttpRequest.newBuilder(control).timeout(Duration.ofSeconds(5))
            .header("Content-Type", "text/xml; charset=\"utf-8\"").header("SOAPAction", "\"" + serviceType + "#" + action + "\"")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IOException("UPnP " + action + " failed: HTTP " + res.statusCode() + " " + res.body());
        return res.body();
    }
}
