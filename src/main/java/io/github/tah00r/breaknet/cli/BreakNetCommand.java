package io.github.tah00r.breaknet.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

@Command(
        name = "breaknet",
        version = "BreakNet 0.1.0",
        description = "Bad networks. Better software.",
        mixinStandardHelpOptions = true,
        subcommands = {
                ProxyCommand.class
        }
)
public final class BreakNetCommand implements Runnable {

    @Spec
    private CommandSpec spec;

    @Override
    public void run() {
        spec.commandLine().usage(System.out);
    }
}