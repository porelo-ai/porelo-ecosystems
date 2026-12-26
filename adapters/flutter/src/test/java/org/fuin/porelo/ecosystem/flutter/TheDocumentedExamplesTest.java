package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Harm prevented: a person trusts an example of the page that the adapter answers otherwise. */
class TheDocumentedExamplesTest {
    private static final Path PAGE = Path.of("../../doc/flutter.md");
    private static final Pattern PIECE =
            Pattern.compile("(?ms)^(?:In `([^`]+)`|Answer):\n\n```\\w+\n(.*?)^```$");

    @TempDir Path root;

    /** One example of the page: its heading and the text up to the next one. */
    record Example(String name, String text) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Example> examples() throws IOException {
        return Stream.of(Files.readString(PAGE).split("(?m)^(?=##+ )"))
                .filter(section -> section.startsWith("### "))
                .map(s -> new Example(s.lines().findFirst().orElseThrow().substring(4), s));
    }

    @ParameterizedTest
    @MethodSource("examples")
    void theAdapterAnswersWhatThePageSays(Example example) throws IOException {
        Path checkout = Files.createDirectories(root.resolve("checkout"));
        Path home = Files.createDirectories(root.resolve("home"));
        List<String> answer = List.of();
        Matcher piece = PIECE.matcher(example.text());
        while (piece.find()) {
            String file = piece.group(1);
            if (file == null) {
                answer = piece.group(2).lines().toList();
                continue;
            }
            Path path = checkout.resolve(file);
            Files.createDirectories(path.getParent());
            Files.writeString(path, piece.group(2));
        }

        assertThat(answer).as("the page shows an answer").isNotEmpty();
        assertThat(
                        new FlutterEcosystem()
                                .detect(checkout, home).findings().stream()
                                        .map(TheDocumentedExamplesTest::shown))
                .as(example.name())
                .containsAll(answer);
    }

    @Test
    void thePageHoldsExamples() throws IOException {
        assertThat(examples()).as("read from the page, not passed by").hasSize(3);
    }

    private static String shown(Finding finding) {
        return "%s = %s (%s)"
                .formatted(
                        finding.key(),
                        finding.unknown() ? "unknown" : finding.value(),
                        finding.file());
    }
}
