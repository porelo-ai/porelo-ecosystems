package org.fuin.porelo.ecosystem.pip;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The versions a project allows: PEP 440's specifiers, with Poetry's caret and tilde.
 *
 * @param clauses the comparisons, all of which must hold; none allows every version
 */
record VersionRange(List<Clause> clauses) {
    private static final Pattern CLAUSE =
            Pattern.compile(
                    "(===|==|!=|~=|<=|>=|<|>|\\^|~|)(\\d{1,8}(?:\\.\\d{1,8}){0,5})(\\.\\*)?");
    private static final int PATCH = 3;

    /** One comparison; {@code prefix} compares only as many numbers as were written. */
    record Clause(String operator, List<Integer> version, boolean prefix) {
        boolean allows(List<Integer> asked) {
            int order = compare(prefix ? cut(asked, version.size()) : asked, version);
            return switch (operator) {
                case "==", "===", "" -> order == 0;
                case "!=" -> order != 0;
                case ">=" -> order >= 0;
                case "<=" -> order <= 0;
                case ">" -> order > 0;
                case "<" -> order < 0;
                case "~=" -> order >= 0 && sameUpTo(asked, version.size() - 1);
                case "~" -> order >= 0 && sameUpTo(asked, Math.min(2, version.size()));
                case "^" -> order >= 0 && sameUpTo(asked, 1);
                default -> throw new IllegalStateException(operator);
            };
        }

        private boolean exact() {
            return List.of("==", "===", "").contains(operator);
        }

        private boolean exactPatch() {
            return exact() && !prefix && version.size() == PATCH;
        }

        private boolean sameUpTo(List<Integer> asked, int count) {
            return compare(cut(asked, count), cut(version, count)) == 0;
        }

        private String written() {
            return operator + text(version) + (prefix ? ".*" : "");
        }
    }

    /**
     * Reads a specifier.
     *
     * @throws IllegalArgumentException where it is written in another form, such as Poetry's "||"
     */
    static VersionRange of(String written) {
        List<Clause> clauses = new ArrayList<>();
        for (String part : written.replaceAll("\\s+", "").split(",")) {
            if (part.isEmpty() || part.equals("*")) {
                continue;
            }
            Matcher clause = CLAUSE.matcher(part);
            if (!clause.matches()) {
                throw new IllegalArgumentException("no plain version specifier");
            }
            clauses.add(
                    new Clause(clause.group(1), numbers(clause.group(2)), clause.group(3) != null));
        }
        return new VersionRange(List.copyOf(clauses));
    }

    boolean allows(List<Integer> version) {
        return clauses.stream().allMatch(clause -> clause.allows(version));
    }

    /** Whether it names one version or one series, so that no newest is looked for. */
    boolean exact() {
        return clauses.stream().anyMatch(Clause::exact);
    }

    /** The one version it names in full, if it does. */
    Optional<String> version() {
        return clauses.size() == 1 && clauses.getFirst().exactPatch()
                ? Optional.of(text(clauses.getFirst().version()))
                : Optional.empty();
    }

    VersionRange and(VersionRange other) {
        return new VersionRange(
                Stream.of(this, other).flatMap(one -> one.clauses().stream()).distinct().toList());
    }

    /** The same, where a patch named exactly also allows the newer ones of its series. */
    VersionRange orNewerPatch() {
        return new VersionRange(clauses.stream().flatMap(VersionRange::orNewer).toList());
    }

    private static Stream<Clause> orNewer(Clause clause) {
        return clause.exactPatch()
                ? Stream.of(
                        new Clause("==", cut(clause.version(), 2), true),
                        new Clause(">=", clause.version(), false))
                : Stream.of(clause);
    }

    /** As {@link #of} reads it. */
    String written() {
        return clauses.stream().map(Clause::written).collect(Collectors.joining(","));
    }

    static List<Integer> numbers(String version) {
        return Stream.of(version.split("\\.")).map(Integer::valueOf).toList();
    }

    static int compare(List<Integer> one, List<Integer> other) {
        for (int i = 0; i < Math.max(one.size(), other.size()); i++) {
            int order =
                    Integer.compare(
                            i < one.size() ? one.get(i) : 0, i < other.size() ? other.get(i) : 0);
            if (order != 0) {
                return order;
            }
        }
        return 0;
    }

    private static String text(List<Integer> version) {
        return version.stream().map(String::valueOf).collect(Collectors.joining("."));
    }

    private static List<Integer> cut(List<Integer> version, int count) {
        return version.subList(0, Math.min(count, version.size()));
    }
}
