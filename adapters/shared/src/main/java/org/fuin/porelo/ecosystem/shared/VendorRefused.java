package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** A vendor answered a request with another status than 200, kept with what it said. */
public final class VendorRefused extends IOException {
    private static final long serialVersionUID = 1L;

    static final int NOT_FOUND = 404;
    private static final int MOST_TEXT = 200;
    private static final Pattern SECONDS = Pattern.compile("\\d{1,9}");
    // Controls, format characters and line separators: the text goes into a draft a person reads.
    private static final Pattern UNSHOWN = Pattern.compile("[\\p{C}\\p{Z}]+");

    private final int status;
    private final transient @Nullable Duration wait;

    private VendorRefused(String message, int status, @Nullable Duration wait) {
        super(message);
        this.status = status;
        this.wait = wait;
    }

    /**
     * Reads a refusal.
     *
     * @param host who answered
     * @param status its status
     * @param headers its headers
     * @param body its body, of any kind
     * @param now the time a wait is counted from
     * @param unsaid whether a text must not be repeated
     * @return the refusal, its message saying who answered what
     */
    public static VendorRefused of(
            String host,
            int status,
            HttpHeaders headers,
            byte[] body,
            Instant now,
            Predicate<String> unsaid) {
        String said = shown(words(headers, new String(body, StandardCharsets.UTF_8)));
        Duration wait = wait(headers, now).orElse(null);
        return new VendorRefused(
                host
                        + " answered "
                        + status
                        + (said.isEmpty() || unsaid.test(said) ? "" : ": " + said)
                        + (wait == null ? "" : "; asked to wait " + wait.toSeconds() + " s"),
                status,
                wait);
    }

    /** The status it answered with. */
    int status() {
        return status;
    }

    /** How long it asked to wait before it is asked again, if it did. */
    Optional<Duration> asksToWait() {
        return Optional.ofNullable(wait);
    }

    // A page of HTML says nothing that fits a line.
    private static String words(HttpHeaders headers, String body) {
        if (body.stripLeading().startsWith("{")) {
            try {
                JsonNode answer = JsonNode.parse(body);
                return answer.at("message")
                        .flatMap(JsonNode::text)
                        .or(() -> answer.at("errorMessage").flatMap(JsonNode::text))
                        .orElse("");
            } catch (IOException e) {
                return "";
            }
        }
        return headers.firstValue("Content-Type").orElse("").startsWith("text/plain")
                ? body.lines().filter(line -> !line.isBlank()).findFirst().orElse("")
                : "";
    }

    /** One line without what does not show, cut to its bound. */
    static String shown(String text) {
        String line = UNSHOWN.matcher(text).replaceAll(" ").strip();
        return line.codePointCount(0, line.length()) <= MOST_TEXT
                ? line
                : line.substring(0, line.offsetByCodePoints(0, MOST_TEXT)) + "...";
    }

    // GitHub sends Retry-After, or only when its limit starts anew.
    private static Optional<Duration> wait(HttpHeaders headers, Instant now) {
        Optional<String> after = headers.firstValue("Retry-After").map(String::strip);
        if (after.isPresent()) {
            return SECONDS.matcher(after.get()).matches()
                    ? Optional.of(Duration.ofSeconds(Long.parseLong(after.get())))
                    : date(after.get()).flatMap(until -> from(now, until));
        }
        if (!headers.firstValue("x-ratelimit-remaining").orElse("").strip().equals("0")) {
            return Optional.empty();
        }
        return headers.firstValue("x-ratelimit-reset")
                .map(String::strip)
                .filter(reset -> reset.matches("\\d{1,11}"))
                .flatMap(reset -> from(now, Instant.ofEpochSecond(Long.parseLong(reset))));
    }

    private static Optional<Instant> date(String written) {
        try {
            return Optional.of(
                    ZonedDateTime.parse(written, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static Optional<Duration> from(Instant now, Instant until) {
        return until.isAfter(now) ? Optional.of(Duration.between(now, until)) : Optional.empty();
    }
}
