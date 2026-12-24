package org.fuin.porelo.ecosystem.flutter;

import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A stable version of the Dart or the Flutter SDK. */
record SdkVersion(int major, int minor, int patch) implements Comparable<SdkVersion> {
    private static final Pattern PLAIN =
            Pattern.compile("(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})(?:\\+[0-9A-Za-z.-]+)?");

    /** A plain version, or empty for a pre-release or anything else. */
    static Optional<SdkVersion> of(String text) {
        Matcher parts = PLAIN.matcher(text);
        if (!parts.matches()) {
            return Optional.empty();
        }
        return Optional.of(
                new SdkVersion(
                        Integer.parseInt(parts.group(1)),
                        Integer.parseInt(parts.group(2)),
                        Integer.parseInt(parts.group(3))));
    }

    @Override
    public int compareTo(SdkVersion other) {
        return Comparator.comparingInt(SdkVersion::major)
                .thenComparingInt(SdkVersion::minor)
                .thenComparingInt(SdkVersion::patch)
                .compare(this, other);
    }

    @Override
    public String toString() {
        return major + "." + minor + "." + patch;
    }
}
