package cfucli.warren.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command(name = "warren", mixinStandardHelpOptions = true, version = "warren 0.1",
    subcommands = {SendCommand.class, ReceiveCommand.class},
    description = {"Send files, directories and text to another computer with a short code.",
        "Compatible with the magic-wormhole clients (wormhole, wormhole-william, wormhole-rs): either end can be one of them.",
        "This is an independent implementation with extensions, not the official magic-wormhole project."})
public final class Warren implements Runnable {
    public static void main(String[] args) {
        if (System.getProperty("sun.net.useExclusiveBind") == null) System.setProperty("sun.net.useExclusiveBind", "false");
        var cli = new CommandLine(new Warren()).setExecutionExceptionHandler((e, cmd, parsed) -> {
            System.err.println("error: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
            if (Boolean.getBoolean("cfucli.warren.debug")) e.printStackTrace();
            return 1;
        });
        System.exit(cli.execute(args));
    }

    @Override
    public void run() { new CommandLine(this).usage(System.out); }
}
