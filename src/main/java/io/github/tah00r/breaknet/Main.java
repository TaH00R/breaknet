package io.github.tah00r.breaknet;

import io.github.tah00r.breaknet.cli.BreakNetCommand;
import picocli.CommandLine;

public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        int exitCode = new CommandLine(new BreakNetCommand())
                .execute(args);

        System.exit(exitCode);
    }
}