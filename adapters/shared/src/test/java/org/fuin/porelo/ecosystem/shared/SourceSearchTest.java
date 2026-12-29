package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a first start that hangs on a huge project, or names the wrong line. */
class SourceSearchTest {
    @TempDir Path root;

    @Test
    void theSearchEndsAfterSoManyFiles() throws IOException {
        for (int i = 0; i < SourceSearch.MOST_FILES; i++) {
            Files.writeString(root.resolve("a%04d.txt".formatted(i)), "");
        }
        Files.writeString(root.resolve("b.txt"), "sign");

        assertThat(search().in(List.of(root))).as("one file past the end").isEmpty();

        Files.delete(root.resolve("a0000.txt"));

        assertThat(search().in(List.of(root))).as("the last file read").isPresent();
    }

    @Test
    void aLinkIsNotFollowed() throws IOException {
        Path other = Files.createDirectory(root.resolve("other"));
        Files.writeString(other.resolve("b.txt"), "sign");
        Path searched = Files.createDirectory(root.resolve("searched"));
        Files.createSymbolicLink(searched.resolve("back"), other);

        assertThat(search().in(List.of(searched))).isEmpty();
    }

    @Test
    void aSwingSourceOfBlankLinesIsReadInNoTimeAndNamesItsLine() throws IOException {
        Files.writeString(root.resolve("A.java"), "\n".repeat(400_000));
        Files.writeString(
                root.resolve("B.java"),
                "\n\nimport javax.swing.JFrame;\n\nclass B extends JFrame {}\n");

        assertTimeoutPreemptively(
                Duration.ofSeconds(10),
                () ->
                        assertThat(JavaViews.swing(List.of(root)))
                                .contains(new SourceSearch.Found(root.resolve("B.java"), 5)));
    }

    private static SourceSearch search() {
        return new SourceSearch(
                SourceSearch.ending(".txt"), folder -> false, Pattern.compile("sign"));
    }
}
