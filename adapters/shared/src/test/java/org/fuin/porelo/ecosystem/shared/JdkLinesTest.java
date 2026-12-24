package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Harm prevented: two adapters that read one checkout write one key with two values. Porelo drops
 * such a key, and the task has no JDK at all.
 */
class JdkLinesTest {
    private static final ToolDownload JAVA_21 = jdk("21.0.13+9", "https://github.com/21.tgz");
    private static final ToolDownload JAVA_25 = jdk("25.0.5.1+2", "https://github.com/25.tgz");

    private static ToolDownload jdk(String version, String url) {
        return new ToolDownload(version, url, "a".repeat(64), Set.of("github.com"));
    }

    private static Finding asked(String file) {
        return Answers.tool("java", "21", new Place(file, 3, Origin.CHECKOUT), "asked");
    }

    @Test
    void noKeyOfTwoAdaptersHoldsTwoValues() {
        Finding maven = asked("pom.xml");
        Finding gradle = asked("build.gradle");
        String java21 = JdkLines.newest("Temurin", 21);
        String java25 = JdkLines.newest("Temurin", 25);

        // Maven builds with 21 and is the root's; Gradle runs on 21 and compiles with 25 as well.
        List<Finding> both =
                Stream.of(
                                List.of(JdkLines.unpacked(maven, java21, JAVA_21, "a")),
                                JdkLines.home(maven, java21, "a"),
                                List.of(JdkLines.unpacked(gradle, java21, JAVA_21, "b")),
                                List.of(JdkLines.unpacked(gradle, java25, JAVA_25, "b")),
                                List.of(JdkLines.rest(gradle, java21, "b")))
                        .flatMap(List::stream)
                        .toList();

        Map<String, Set<String>> values =
                both.stream()
                        .collect(
                                Collectors.groupingBy(
                                        Finding::key,
                                        TreeMap::new,
                                        Collectors.mapping(Finding::value, Collectors.toSet())));
        assertThat(values)
                .as("each key's values")
                .allSatisfy((key, all) -> assertThat(all).hasSize(1));
        assertThat(values.keySet())
                .as("in Porelo's order both are unpacked before one is linked")
                .containsSubsequence(
                        "run.1-java-21", "run.1-java-25", "run.1-java-home", "run.1-java-rest");
    }

    @ParameterizedTest
    @CsvSource({
        "Temurin, 21.0.4_7, java-21.0.4-7",
        "Temurin, 21.0.13+9-LTS, java-21.0.13-9-lts",
        "GraalVM, 25.0.5.1, graalvm-25.0.5.1",
        "GraalVM, 21, graalvm-21.0",
        "Temurin, 21..0, java-21.0",
        "Temurin, 21.0.1_11111111111111111111111111111111111111111111, java-21.0.1-1111111111111111111111111"
    })
    void aPinsFolderIsAPlainNameAndNeverTheNewests(String vendor, String version, String folder) {
        assertThat(JdkLines.pinned(vendor, version)).as("under /opt").isEqualTo(folder);
        assertThat(ToolLines.link(folder)).as("a name the lines take").contains(folder);
    }

    @Test
    void onlyALineThatUnpacksAJdkCountsAsOne() {
        Finding at = asked("pom.xml");

        assertThat(JdkLines.anyUnpacked(List.of(JdkLines.rest(at, "java-21", "n"))))
                .as("a line that links brings none")
                .isFalse();
        assertThat(
                        JdkLines.anyUnpacked(
                                List.of(JdkLines.unpacked(at, "graalvm-25.0.5.1", JAVA_25, "n"))))
                .as("a pinned GraalVM is a JDK")
                .isTrue();
    }

    /** Harm prevented: a second JDK takes the place of the one the image already has. */
    @Test
    void theLineForWhatIsMissingNeverReplacesACommand() {
        assertThat(JdkLines.rest(asked("build.gradle"), "java-21", "n").value())
                .as("only a name neither found nor held by a broken link")
                .contains("in /opt/java-21/bin/*;")
                .contains("command -v \"${f##*/}\" >/dev/null ||")
                .contains("[ -L /usr/local/bin/\"${f##*/}\" ] ||")
                .doesNotContain("ln -sf");
    }
}
