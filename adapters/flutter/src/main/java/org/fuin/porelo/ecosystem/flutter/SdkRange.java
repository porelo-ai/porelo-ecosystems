package org.fuin.porelo.ecosystem.flutter;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The stable versions of an SDK or a package a pubspec's constraint allows, as pub reads it.
 *
 * @param from the lowest, or null for any
 * @param fromIncluded whether the lowest is allowed itself
 * @param to the highest, or null for any
 * @param toIncluded whether the highest is allowed itself
 */
record SdkRange(
        @Nullable SdkVersion from,
        boolean fromIncluded,
        @Nullable SdkVersion to,
        boolean toIncluded) {
    static final SdkRange ANY = new SdkRange(null, false, null, false);

    // One comparison; a pre-release's suffix is dropped, as only stable versions are ever chosen,
    // and so is a build number, which follows the version without one.
    private static final Pattern PART =
            Pattern.compile(
                    "\\s*(\\^|>=|<=|>|<|)\\s*(\\d+\\.\\d+\\.\\d+)(-[0-9A-Za-z.-]+)?"
                            + "(\\+[0-9A-Za-z.-]+)?");

    /** Reads a constraint, or answers empty when it is none. */
    static Optional<SdkRange> parse(String text) {
        String rest = text.strip();
        if (rest.isEmpty()) {
            return Optional.empty();
        }
        if (rest.equals("any")) {
            return Optional.of(ANY);
        }
        SdkRange all = ANY;
        while (!rest.isEmpty()) {
            Matcher part = PART.matcher(rest);
            if (!part.lookingAt()) {
                return Optional.empty();
            }
            Optional<SdkVersion> version = SdkVersion.of(part.group(2));
            if (version.isEmpty()) {
                return Optional.empty();
            }
            all =
                    all.and(
                            comparison(
                                    part.group(1),
                                    version.get(),
                                    part.group(3) != null,
                                    part.group(4) != null));
            rest = rest.substring(part.end()).strip();
        }
        return Optional.of(all);
    }

    private static SdkRange comparison(
            String sign, SdkVersion version, boolean preRelease, boolean build) {
        return switch (sign) {
            case "^" -> new SdkRange(version, true, nextBreaking(version), false);
            case ">=" -> new SdkRange(version, true, null, false);
            // The stable release follows its own pre-releases.
            case ">" -> new SdkRange(version, preRelease, null, false);
            case "<=" -> new SdkRange(null, false, version, !preRelease);
            case "<" -> new SdkRange(null, false, version, build && !preRelease);
            default -> new SdkRange(version, !preRelease, version, !preRelease);
        };
    }

    private static SdkVersion nextBreaking(SdkVersion version) {
        return version.major() > 0
                ? new SdkVersion(version.major() + 1, 0, 0)
                : new SdkVersion(0, version.minor() + 1, 0);
    }

    /**
     * A constraint on Dart as Dart 3 reads it: one below 3.0.0 that starts at 2.12 or later counts
     * as below 4.0.0, since every null-safe package runs there.
     */
    SdkRange asDart3ReadsIt() {
        SdkVersion three = new SdkVersion(3, 0, 0);
        if (three.equals(to)
                && !toIncluded
                && from != null
                && from.compareTo(new SdkVersion(2, 12, 0)) >= 0) {
            return new SdkRange(from, fromIncluded, new SdkVersion(4, 0, 0), false);
        }
        return this;
    }

    /**
     * A constraint on Flutter as pub reads it in a package it resolves: its upper bound counts only
     * where the package's constraint on Dart starts at 3.9 or later. One version alone stays that.
     */
    SdkRange asPubReadsFlutter(SdkRange dart) {
        boolean boundCounts =
                dart.from != null && dart.from.compareTo(new SdkVersion(3, 9, 0)) >= 0;
        return boundCounts || isExact() ? this : new SdkRange(from, fromIncluded, null, false);
    }

    /** What both allow. */
    SdkRange and(SdkRange other) {
        SdkRange low = this;
        if (startsBefore(other)) {
            low = other;
        }
        SdkRange high = this;
        if (other.endsBefore(this)) {
            high = other;
        }
        return new SdkRange(low.from, low.fromIncluded, high.to, high.toIncluded);
    }

    /** Whether the other leaves out what this one allows first. */
    boolean startsBefore(SdkRange other) {
        if (other.from == null) {
            return false;
        }
        int order = from == null ? -1 : from.compareTo(other.from);
        return order < 0 || order == 0 && fromIncluded && !other.fromIncluded;
    }

    /** Whether this one leaves out what the other allows last. */
    boolean endsBefore(SdkRange other) {
        if (to == null) {
            return false;
        }
        int order = other.to == null ? -1 : to.compareTo(other.to);
        return order < 0 || order == 0 && !toIncluded && other.toIncluded;
    }

    /** Whether it allows one version alone. */
    boolean isExact() {
        return from != null && from.equals(to) && fromIncluded && toIncluded;
    }

    /** Whether no version at all is allowed. */
    boolean isEmpty() {
        if (from == null || to == null) {
            return false;
        }
        int order = from.compareTo(to);
        return order > 0 || order == 0 && !(fromIncluded && toIncluded);
    }

    /** Whether it allows this version or any later one. */
    boolean reaches(SdkVersion version) {
        return !and(new SdkRange(version, true, null, false)).isEmpty();
    }

    /** Whether a version meets the constraint. */
    boolean allows(SdkVersion version) {
        int above = from == null ? 1 : version.compareTo(from);
        int below = to == null ? -1 : version.compareTo(to);
        return (above > 0 || above == 0 && fromIncluded) && (below < 0 || below == 0 && toIncluded);
    }

    /** The constraint in pub's own words, which {@link #parse} reads back. */
    @Override
    public String toString() {
        if (isExact()) {
            return String.valueOf(from);
        }
        String low = from == null ? "" : (fromIncluded ? ">=" : ">") + from;
        String high = to == null ? "" : (toIncluded ? "<=" : "<") + to;
        String both = (low + " " + high).strip();
        return both.isEmpty() ? "any" : both;
    }
}
