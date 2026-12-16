package io.github.tah00r.breaknet;

import org.junit.jupiter.api.Test;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MainTest {
    @Test
    void enablesNoDelayByDefault() {
        var properties = new Properties();
        Main.configureHttpServer(properties);
        assertEquals("true", properties.getProperty("sun.net.httpserver.nodelay"));
    }

    @Test
    void respectsExplicitNoDelayOverride() {
        var properties = new Properties();
        properties.setProperty("sun.net.httpserver.nodelay", "false");
        Main.configureHttpServer(properties);
        assertEquals("false", properties.getProperty("sun.net.httpserver.nodelay"));
    }
}
