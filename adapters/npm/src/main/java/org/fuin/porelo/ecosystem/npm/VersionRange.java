package org.fuin.porelo.ecosystem.npm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A range of versions as npm writes it, for stable versions only: {@code ^20.19 || >=22.12}. */
final class VersionRange {
    private static final Pattern PART =
            Pattern.compile(
                    "(\\^|~>?|>=|<=|>|<|=)?\\s*v?(\\d{1,6}|[xX*])(?:\\.(\\d{1,6}|[xX*]))?"
                            + "(?:\\.(\\d{1,6}|[xX*]))?(?:[-+][0-9A-Za-z.+-]+)?");
    private static final Pattern HYPHEN = Pattern.compile("(\\S+)\\s+-\\s+(\\S+)");
    private static final Pattern EXACT =
            Pattern.compile("\\d{1,6}\\.\\d{1,6}\\.\\d{1,6}(-[0-9A-Za-z.-]+)?");
    private static final long STEP = 1_000_000L;
    private static final long END = Long.MAX_VALUE;

    /** From the first version taken to the first one no longer taken. */
    private record Span(long from, long to) {}

    private final List<List<Span>> any;

    private VersionRange(List<List<Span>> any) {
        this.any = any;
    }

    /**
     * Reads a range.
     *
     * @throws IllegalArgumentException when it is none
     */
    static VersionRange of(String written) {
        return new VersionRange(
                Arrays.stream(written.split("\\|\\|", -1)).map(VersionRange::all).toList());
    }

    /** Whether a stable version, {@code v24.1.0} or {@code 24.1.0}, lies in it. */
    boolean takes(String version) {
        long number = number(version);
        return any.stream()
                .anyMatch(all -> all.stream().allMatch(s -> s.from() <= number && number < s.to()));
    }

    /** Whether it takes any stable version of a major. */
    boolean takesAnyOf(long major) {
        long from = number(major, 0, 0);
        long to = number(major + 1, 0, 0);
        return any.stream()
                .anyMatch(
                        all ->
                                all.stream().mapToLong(Span::from).reduce(from, Math::max)
                                        < all.stream().mapToLong(Span::to).reduce(to, Math::min));
    }

    /** Whether a version is in a range as written; one nobody can read excludes nothing. */
    static boolean meets(String range, String version) {
        try {
            return of(range).takes(version);
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    /** The major of a stable version. */
    static long major(String version) {
        return number(version) / STEP / STEP;
    }

    /** Whether every version it takes lies below a stable one. */
    boolean endsBelow(String version) {
        long number = number(version);
        return any.stream().allMatch(all -> all.stream().anyMatch(s -> s.to() <= number));
    }

    /** What two ranges both take, as a range is written. */
    static String both(String one, String other) {
        List<String> joined = new ArrayList<>();
        for (String left : one.split("\\|\\|", -1)) {
            for (String right : other.split("\\|\\|", -1)) {
                joined.add((plain(left) + " " + plain(right)).strip());
            }
        }
        return String.join(" || ", joined);
    }

    /** Whether one version is written, a pre-release too, and no range of them. */
    static boolean isExact(String written) {
        return EXACT.matcher(written).matches();
    }

    /** Whether one version is written that is no pre-release. */
    static boolean isStable(String written) {
        return isExact(written) && written.indexOf('-') < 0;
    }

    private static String plain(String all) {
        Matcher hyphen = HYPHEN.matcher(all.strip());
        return hyphen.matches() ? ">=" + hyphen.group(1) + " <=" + hyphen.group(2) : all.strip();
    }

    /** A stable version as one number, which orders as the versions do. */
    static long number(String version) {
        Matcher parts = PART.matcher(version);
        if (!parts.matches() || parts.group(4) == null) {
            throw new IllegalArgumentException("no exact version");
        }
        return number(part(parts, 2), part(parts, 3), part(parts, 4));
    }

    private static List<Span> all(String written) {
        String text = written.strip();
        if (text.isEmpty()) {
            return List.of(new Span(0, END));
        }
        String joined = plain(text).replaceAll("([<>=^~])\\s+", "$1").replace(',', ' ');
        return Arrays.stream(joined.split("\\s+")).map(VersionRange::span).toList();
    }

    private static Span span(String written) {
        Matcher parts = PART.matcher(written);
        if (!parts.matches()) {
            throw new IllegalArgumentException("no range of versions");
        }
        long major = part(parts, 2);
        long minor = major < 0 ? -1 : part(parts, 3);
        long patch = minor < 0 ? -1 : part(parts, 4);
        long from = number(Math.max(major, 0), Math.max(minor, 0), Math.max(patch, 0));
        // The first version behind what is written, however much of it is written.
        long behind =
                major < 0
                        ? END
                        : minor < 0
                                ? number(major + 1, 0, 0)
                                : patch < 0 ? number(major, minor + 1, 0) : from + 1;
        String sign = parts.group(1) == null ? "=" : parts.group(1);
        return switch (sign) {
            case ">=" -> new Span(from, END);
            case ">" -> new Span(behind, END);
            case "<" -> new Span(0, from);
            case "<=" -> new Span(0, behind);
            case "^" -> new Span(from, caret(major, minor, patch, behind));
            case "~", "~>" -> new Span(from, minor < 0 ? behind : number(major, minor + 1, 0));
            default -> new Span(from, behind);
        };
    }

    private static long caret(long major, long minor, long patch, long behind) {
        if (major > 0) {
            return number(major + 1, 0, 0);
        }
        return minor > 0 ? number(0, minor + 1, 0) : behind;
    }

    private static long part(Matcher parts, int group) {
        String text = parts.group(group);
        return text == null || !Character.isDigit(text.charAt(0)) ? -1 : Long.parseLong(text);
    }

    private static long number(long major, long minor, long patch) {
        return (major * STEP + minor) * STEP + patch;
    }
}
