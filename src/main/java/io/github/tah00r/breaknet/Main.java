package io.github.tah00r.breaknet;

import io.github.tah00r.breaknet.cli.BreakNetCommand;
import picocli.CommandLine;

public final class Main {

    private Main() {
    }

    static void configureHttpServer(java.util.Properties properties) {
        properties.putIfAbsent("sun.net.httpserver.nodelay", "true");
    }

    public static void main(String[] args) {
        configureHttpServer(System.getProperties());
        int exitCode = new CommandLine(new BreakNetCommand())
                .execute(args);

        System.exit(exitCode);
    }
}
