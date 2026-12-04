package cfucli.warren.cli;

import module java.base;
import cfucli.warren.wormhole.*;
import picocli.CommandLine.*;

@Command(name = "send", mixinStandardHelpOptions = true, description = "Send a file, a directory or a text; prints the code to give the receiver.")
public final class SendCommand implements Callable<Integer> {
    @Parameters(arity = "0..1", paramLabel = "PATH", description = "The file or directory to send.")
    Path path;

    @Option(names = "--text", paramLabel = "TEXT", description = "Send this text instead of a file.")
    String text;

    @Option(names = "--code-words", paramLabel = "N", description = "Words in the code after the number, default ${DEFAULT-VALUE}.")
    int codeWords = 2;

    @Option(names = "--code", paramLabel = "CODE", description = "Use this code (number-words) instead of a new one, as agreed with the receiver.")
    String code;

    @Mixin
    ConnectionOptions connection;

    @Override
    public Integer call() throws Exception {
        if ((path == null) == (text == null)) {
            System.err.println("give either a PATH or --text");
            return 2;
        }
        var w = new Wormhole(connection.config().codeWords(codeWords).code(code));
        var progress = new ProgressLine();
        var t = text != null ? w.sendText(text, progress) : w.send(path, progress);
        System.out.println("Wormhole code is: " + t.code());
        System.out.println("On the other computer, run: warren receive " + t.code() + "   (or: wormhole receive " + t.code() + ")");
        Runtime.getRuntime().addShutdownHook(new Thread(t::cancel));
        var r = t.await();
        connection.report("sent", r);
        return 0;
    }
}
