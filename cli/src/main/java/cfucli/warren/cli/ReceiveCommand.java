package cfucli.warren.cli;

import module java.base;
import cfucli.warren.wormhole.*;
import picocli.CommandLine.*;

@Command(name = "receive", mixinStandardHelpOptions = true, description = "Receive what the sender offers under the code.")
public final class ReceiveCommand implements Callable<Integer> {
    @Parameters(paramLabel = "CODE", description = "The code the sender gave you, like 7-crossover-clockwork.")
    String code;

    @Option(names = {"-o", "--output-dir"}, paramLabel = "DIR", description = "Where a file or directory lands, default the current directory.")
    Path dir = Path.of(".");

    @Mixin
    ConnectionOptions connection;

    @Override
    public Integer call() throws Exception {
        var t = new Wormhole(connection.config()).receive(code.trim(), dir, new ProgressLine());
        Runtime.getRuntime().addShutdownHook(new Thread(t::cancel));
        var r = t.await();
        if (r.text() != null) System.out.println(r.text());
        else System.out.println(r.path().toAbsolutePath().normalize());
        System.err.println("received " + ProgressLine.size(r.bytes() == null ? 0 : r.bytes()) + " in " + r.millis() + " ms via " + r.connection());
        return 0;
    }
}
