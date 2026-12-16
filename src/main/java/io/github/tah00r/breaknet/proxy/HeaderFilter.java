package io.github.tah00r.breaknet.proxy;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class HeaderFilter {

    private static final Set<String> EXCLUDED = Set.of(
            "connection",
            "keep-alive",
            "proxy-authenticate",
            "proxy-authorization",
            "proxy-connection",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade",
            "host",
            "content-length",
            "expect"
    );

    private HeaderFilter() {
    }

    public static Set<String> excludedHeaders(
            Map<String, List<String>> headers
    ) {
        Set<String> excluded = new HashSet<>(EXCLUDED);

        headers.forEach((name, values) -> {
            if (name.equalsIgnoreCase("connection")) {
                for (String value : values) {
                    for (String token : value.split(",")) {
                        excluded.add(
                                token.trim()
                                        .toLowerCase(Locale.ROOT)
                        );
                    }
                }
            }
        });

        return excluded;
    }

    public static boolean shouldForward(
            String name,
            Set<String> excluded
    ) {
        return !excluded.contains(
                name.toLowerCase(Locale.ROOT)
        );
    }
}