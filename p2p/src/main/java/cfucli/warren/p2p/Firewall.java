package cfucli.warren.p2p;

import module java.base;

import static cfucli.warren.p2p.FirewallFacts.*;

/**
 * Reads the Windows firewall's inbound rules for a program, without administrator rights and in any system
 * language: through the firewall's COM interface (HNetCfg.FwPolicy2) from PowerShell, about 0.4 s. A block rule
 * wins over an allow rule, as in Windows itself. On other systems every answer is "unknown".
 */
public final class Firewall {
    static final int TCP = 6, UDP = 17, ANY = 256, BLOCK = 0, ALLOW = 1;
    static final Map<Integer, String> NETWORKS = Map.of(1, "domain", 2, "private", 4, "public");

    private Firewall() {}

    /** The program this process runs as (cfucli.exe for the installed app, java.exe in development). */
    public static FirewallFacts check() {
        return check(ProcessHandle.current().info().command().orElse(null));
    }

    public static FirewallFacts check(String program) {
        var facts = new FirewallFacts().program(program);
        if (!System.getProperty("os.name", "").startsWith("Windows")) return facts.error("not Windows");
        if (program == null) return facts.error("cannot tell which program this process runs as");
        try {
            return read(facts, run(script(program)));
        } catch (IOException | RuntimeException e) {
            return facts.error(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return facts.error("interrupted");
        }
    }

    static String script(String program) throws IOException {
        try (var in = Firewall.class.getResourceAsStream("firewall.ps1")) {
            return "$program = '" + program.replace("'", "''") + "'\n" + new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static List<String> run(String script) throws IOException, InterruptedException {
        var encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        var ps = Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        var p = new ProcessBuilder(ps.toString(), "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
            .redirectErrorStream(true).start();
        p.getOutputStream().close();
        var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroyForcibly();
        return out.lines().map(String::trim).filter(l -> l.matches("(profile|rule|admin)\\|.*")).toList();
    }

    static FirewallFacts read(FirewallFacts facts, List<String> lines) {
        var profiles = 0;
        var on = false;
        var blockAll = false;
        var rules = new ArrayList<int[]>();
        for (var l : lines) {
            var f = l.split("\\|");
            switch (f[0]) {
                case "profile" -> {
                    var bit = Integer.parseInt(f[1]);
                    profiles |= bit;
                    facts.network(facts.network() == null ? NETWORKS.get(bit) : facts.network() + "+" + NETWORKS.get(bit));
                    on |= Boolean.parseBoolean(f[2]);
                    blockAll |= Boolean.parseBoolean(f[3]);
                }
                case "rule" -> rules.add(new int[] {Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])});
                case "admin" -> facts.admin(Boolean.parseBoolean(f[1]));
                default -> {}
            }
        }
        if (facts.network() == null) return facts.error("the firewall reported no network");
        facts.on(on);
        if (!on) return facts.tcp(ALLOWED).udp(ALLOWED);
        if (blockAll) return facts.tcp(BLOCKED).udp(BLOCKED);
        return facts.tcp(verdict(rules, profiles, TCP)).udp(verdict(rules, profiles, UDP));
    }

    static String verdict(List<int[]> rules, int profiles, int protocol) {
        var mine = rules.stream().filter(r -> (r[1] & profiles) != 0 && (r[2] == protocol || r[2] == ANY)).toList();
        if (mine.stream().anyMatch(r -> r[0] == BLOCK)) return BLOCKED;
        if (mine.stream().anyMatch(r -> r[0] == ALLOW)) return ALLOWED;
        return NO_RULE;
    }
}
