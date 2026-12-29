package org.fuin.porelo.ecosystem.shared;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;

/** Writes the tools of an answer as the contract takes them. */
public final class Tools {
    /** What Detect says of a tool whose version only Resolve can choose. */
    public static final String NOT_LOOKED_UP = "not looked up";

    private static final List<String> SETS_UP = List.of("package.", "run.", "env.");

    private Tools() {}

    /**
     * A tool of the answer.
     *
     * @param key its key, a word of the contract's list
     * @param name its name for a person
     * @param version the version a task gets, or nothing when none is known
     * @param failure why it is not set up as asked, or nothing
     * @param asks what the project asks of it, each named once
     * @param findings the findings that may set it up; those that only say what is asked are left
     *     out
     * @return the tool
     */
    public static Tool tool(
            String key,
            String name,
            String version,
            String failure,
            List<ToolAsk> asks,
            List<Finding> findings) {
        return new Tool(
                key, name, version, failure, asks.stream().distinct().toList(), keys(findings));
    }

    /**
     * What one place asks of a tool.
     *
     * @param value the version or range
     * @param place where it is asked
     * @return the ask, or nothing when no version is asked or no file asks it
     */
    public static Optional<ToolAsk> ask(String value, Place place) {
        return value.isBlank() || place.file().isEmpty()
                ? Optional.empty()
                : Optional.of(
                        new ToolAsk(
                                value.strip(),
                                place.file(),
                                place.line(),
                                Answers.origin(place.origin())));
    }

    /**
     * Two reasons as one text.
     *
     * @param one a reason, or nothing
     * @param other another, or nothing
     * @return both, each said once
     */
    public static String both(String one, String other) {
        return String.join(
                "; ", Stream.of(one, other).filter(text -> !text.isEmpty()).distinct().toList());
    }

    /**
     * What a version leaves unmet of what is asked.
     *
     * @param asks what the project asks
     * @param version the version a task gets, or nothing when none is known
     * @param meets whether that version meets an ask; true for one nobody can compare
     * @return each ask it does not meet, with its place, or nothing
     */
    public static String unmet(List<ToolAsk> asks, String version, Predicate<ToolAsk> meets) {
        return version.isEmpty()
                ? ""
                : String.join(
                        "; ",
                        asks.stream()
                                .filter(meets.negate())
                                .map(
                                        ask ->
                                                ask.value()
                                                        + " is asked in "
                                                        + ask.file()
                                                        + (ask.line() > 0 ? ":" + ask.line() : "")
                                                        + ", which "
                                                        + version
                                                        + " does not meet")
                                .distinct()
                                .toList());
    }

    static List<String> keys(List<Finding> findings) {
        return findings.stream()
                .filter(one -> !one.unknown())
                .map(Finding::key)
                .filter(key -> SETS_UP.stream().anyMatch(key::startsWith))
                .distinct()
                .toList();
    }
}
