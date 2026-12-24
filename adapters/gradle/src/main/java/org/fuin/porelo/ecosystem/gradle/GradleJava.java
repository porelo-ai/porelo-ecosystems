package org.fuin.porelo.ecosystem.gradle;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Which JDKs a Gradle version runs on, as its compatibility page says. */
final class GradleJava {
    /** The long-term releases, the newest first. */
    static final List<Integer> LONG_TERM = List.of(25, 21, 17, 11, 8);

    private static final Pattern VERSION = Pattern.compile("^(\\d{1,4})(?:\\.(\\d{1,3}))?");
    private static final int LOWEST_SINCE_9 = 17;

    // Each JDK with the first Gradle that runs on it, as major * 1000 + minor.
    private static final Map<Integer, Integer> SINCE =
            Map.ofEntries(
                    Map.entry(8, 2_000),
                    Map.entry(9, 4_003),
                    Map.entry(10, 4_007),
                    Map.entry(11, 5_000),
                    Map.entry(12, 5_004),
                    Map.entry(13, 6_000),
                    Map.entry(14, 6_003),
                    Map.entry(15, 6_007),
                    Map.entry(16, 7_000),
                    Map.entry(17, 7_003),
                    Map.entry(18, 7_005),
                    Map.entry(19, 7_006),
                    Map.entry(20, 8_003),
                    Map.entry(21, 8_005),
                    Map.entry(22, 8_008),
                    Map.entry(23, 8_010),
                    Map.entry(24, 8_014),
                    Map.entry(25, 9_001),
                    Map.entry(26, 9_004),
                    Map.entry(27, 9_008));

    private final int gradle;

    /**
     * The JDKs of one version.
     *
     * @param version the version, empty for the newest
     */
    GradleJava(Optional<String> version) {
        Matcher parts = VERSION.matcher(version.orElse(""));
        this.gradle =
                parts.find()
                        ? Integer.parseInt(parts.group(1)) * 1_000
                                + (parts.group(2) == null ? 0 : Integer.parseInt(parts.group(2)))
                        : Integer.MAX_VALUE;
    }

    /** Whether Gradle itself starts on a JDK. */
    boolean runsOn(int major) {
        Integer since = SINCE.get(major);
        return since != null && gradle >= since && (gradle < 9_000 || major >= LOWEST_SINCE_9);
    }

    /** The newest long-term JDK it runs on. */
    int newestLongTerm() {
        return LONG_TERM.stream().filter(this::runsOn).findFirst().orElse(LONG_TERM.getLast());
    }
}
