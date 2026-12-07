package dev.kaizen.kztier;

import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DurationParser {
    private static final Pattern PART = Pattern.compile("(\\d+)([dhms])", Pattern.CASE_INSENSITIVE);

    private DurationParser() {
    }

    public static Duration parse(String input) {
        Matcher matcher = PART.matcher(input);
        long seconds = 0;
        int end = 0;
        while (matcher.find()) {
            if (matcher.start() != end) {
                throw new IllegalArgumentException("Invalid duration: " + input);
            }
            long amount = Long.parseLong(matcher.group(1));
            long multiplier = switch (matcher.group(2).toLowerCase()) {
                case "d" -> 86_400;
                case "h" -> 3_600;
                case "m" -> 60;
                case "s" -> 1;
                default -> throw new IllegalArgumentException("Invalid duration unit");
            };
            seconds = Math.addExact(seconds, Math.multiplyExact(amount, multiplier));
            end = matcher.end();
        }
        if (end != input.length() || seconds <= 0) {
            throw new IllegalArgumentException("Invalid duration: " + input);
        }
        return Duration.ofSeconds(seconds);
    }
}
