package io.github.tah00r.breaknet.scenario;

import java.time.Duration;
import java.util.regex.Pattern;

public final class DurationParser {

    private static final Pattern FORMAT =
            Pattern.compile("([0-9]+)(ms|s|m|h)");

    private DurationParser() {
    }

    public static Duration parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException(
                    "Duration is required"
            );
        }

        var matcher = FORMAT.matcher(value.trim());

        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "Invalid duration: " + value
            );
        }

        try {
            long amount = Long.parseLong(matcher.group(1));

            Duration duration = switch (matcher.group(2)) {
                case "ms" -> Duration.ofMillis(amount);
                case "s" -> Duration.ofSeconds(amount);
                case "m" -> Duration.ofMinutes(amount);
                case "h" -> Duration.ofHours(amount);
                default -> throw new IllegalArgumentException(
                        "Unsupported duration unit"
                );
            };

            if (duration.isZero()
                    || duration.compareTo(Duration.ofDays(1)) > 0) {
                throw new IllegalArgumentException(
                        "Duration must be between 1ms and 24h"
                );
            }

            return duration;

        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Duration is too large: " + value,
                    exception
            );
        }
    }
}