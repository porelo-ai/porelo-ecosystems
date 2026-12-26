package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Harm prevented: a person trusts an example of the page that the adapter answers otherwise. */
class TheDocumentedExamplesTest extends DetectionCase {
    private static final Path PAGE = Path.of("../../doc/maven.md");
    private static final Pattern PIECE =
            Pattern.compile(
                    "(?ms)^(?:In (your home folder's )?`([^`]+)`|Answer):\n\n```\\w+\n(.*?)^```$");

    /** One example of the page: its heading and the text up to the next one. */
    record Example(String name, String text) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Example> examples() throws IOException {
        return Stream.of(Files.readString(PAGE).split("(?m)^(?=##+ )"))
                .filter(section -> section.startsWith("### ") && section.contains("\nAnswer:\n"))
                .map(s -> new Example(s.lines().findFirst().orElseThrow().substring(4), s));
    }

    @ParameterizedTest
    @MethodSource("examples")
    void theAdapterAnswersWhatThePageSays(Example example) throws IOException {
        f.pom("pom.xml", project("shop", ""));
        List<String> answer = List.of();
        Matcher piece = PIECE.matcher(example.text());
        while (piece.find()) {
            if (piece.group(2) == null) {
                answer = piece.group(3).lines().toList();
            } else {
                write(piece.group(1) == null ? f.checkout : f.home, piece.group(2), piece.group(3));
            }
        }

        assertThat(answer).as("the page shows an answer").isNotEmpty();
        assertThat(detect().findings().stream().map(TheDocumentedExamplesTest::shown))
                .as(example.name())
                .containsAll(answer);
    }

    @Test
    void thePageHoldsExamples() throws IOException {
        assertThat(examples()).as("read from the page, not passed by").hasSize(7);
    }

    private static void write(Path folder, String file, String text) throws IOException {
        Path path = folder.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, file.equals("pom.xml") ? project("shop", text) : text);
    }

    private static String shown(Finding finding) {
        return "%s = %s (%s)"
                .formatted(
                        finding.key(),
                        finding.unknown() ? "unknown" : finding.value(),
                        finding.file());
    }
}
