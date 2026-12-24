package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Harm prevented: a tool's name written by a later adapter runs as a command in the image, as root.
 */
class ToolLinesTest {
    private static final ToolDownload TOOL =
            new ToolDownload(
                    "21", "https://github.com/a.tgz", "a".repeat(64), Set.of("github.com"));

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "java;echo marker",
                "../etc",
                "a b",
                "java/bin",
                "Java",
                "-java",
                "java-..",
                "..",
                "java."
            })
    void aNameThatIsNoPlainFolderNameIsRefused(String name) {
        assertThatThrownBy(() -> ToolLines.install(name, TOOL))
                .as("'%s' would leave the folder under /opt, or the line", name)
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolLines.unpack(name, TOOL))
                .as("'%s' unpacked alone too", name)
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolLines.link(name))
                .as("'%s' linked", name)
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolLines.linkBeside(name))
                .as("'%s' beside another tool", name)
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolLines.linkMissing(name))
                .as("'%s' where the image has none", name)
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolLines.installProgram(name, TOOL))
                .as("'%s' would leave /usr/local/bin, or the line", name)
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aProgramIsCheckedBeforeItReachesThePath() {
        ToolDownload shfmt =
                new ToolDownload(
                        "3.12.0",
                        "https://github.com/mvdan/sh/releases/download/v3.12.0/shfmt_v3.12.0_linux_amd64",
                        "d".repeat(64),
                        Set.of("github.com"));

        assertThat(ToolLines.installProgram("shfmt", shfmt))
                .as("fetched aside, checked, and only then installed where the build finds it")
                .isEqualTo(
                        "RUN set -eu; curl -fsSL -o /tmp/shfmt"
                                + " 'https://github.com/mvdan/sh/releases/download/v3.12.0/shfmt_v3.12.0_linux_amd64';"
                                + " echo '"
                                + "d".repeat(64)
                                + "  /tmp/shfmt' | sha256sum -c -;"
                                + " install -m 0755 /tmp/shfmt /usr/local/bin/shfmt; rm /tmp/shfmt;");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"java", "maven", "graalvm", "node-22", "java-25.0.3-11", "graalvm-25.6.5.1"})
    void aPlainFolderNameIsTaken(String name) {
        assertThat(ToolLines.install(name, TOOL))
                .as("the tool goes under its own folder")
                .contains("mkdir -p /opt/" + name + ";");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../bin/x", "/bin/x", "a b", "bin/$(x)", "bin/"})
    void aProgramOutsideTheToolsFolderIsRefused(String program) {
        assertThatThrownBy(() -> ToolLines.install("node", TOOL, List.of("bin/node", program)))
                .as("'%s' would leave the folder, or the line", program)
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Harm prevented: an archive is unpacked by the wrong program, and the image never builds. */
    @ParameterizedTest
    @CsvSource({
        "https://github.com/a.tar.gz, tar xzf, ''",
        "https://github.com/a.tgz, tar xzf, ''",
        "https://github.com/a.tar.xz, tar xJf, xz-utils",
        "https://github.com/a.zip, unzip -q, unzip"
    })
    void anArchiveIsUnpackedByWhatItsNameSays(String url, String by, String needed) {
        ToolDownload tool = new ToolDownload("1", url, "a".repeat(64), Set.of("github.com"));

        assertThat(ToolLines.unpack("tool", tool)).as("unpacked by").contains(" " + by + " ");
        assertThat(ToolLines.unpackedBy(tool).orElse(""))
                .as("the package the image needs for it")
                .isEqualTo(needed);
    }

    @Test
    void aToolsProgramsAreLinkedFromWhereTheyLie() {
        assertThat(ToolLines.install("dart", TOOL, List.of("bin/dart", "dartaotruntime")))
                .as("named, unpacked and then linked")
                .contains("tar xzf /tmp/dart.tgz -C /opt/dart")
                .endsWith("ln -sf /opt/dart/bin/dart /opt/dart/dartaotruntime /usr/local/bin/");
    }

    /** Harm prevented: a zip's hidden files are lost, or its folder stays in the way. */
    @Test
    void aZipsTopFolderIsLeftAwayWithNothingLost() {
        ToolDownload zip =
                new ToolDownload(
                        "1", "https://github.com/a.zip", "a".repeat(64), Set.of("github.com"));

        assertThat(ToolLines.unpack("dart", zip))
                .as("unpacked aside, moved with hidden files, and cleaned up")
                .contains("unzip -q /tmp/dart.zip -d /tmp/dart; cp -a /tmp/dart/*/. /opt/dart/;")
                .endsWith("rm -r /tmp/dart.zip /tmp/dart;");
    }
}
