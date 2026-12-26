package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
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

    private static final ToolArchives PAIR =
            new ToolArchives(
                    found("https://github.com/x64.tgz", "a"),
                    found("https://github.com/arm64.tgz", "b"));

    private static ToolArchives.Archive found(String url, String digit) {
        return new ToolArchives.Found(
                new ToolDownload("21", url, digit.repeat(64), Set.of("github.com")));
    }

    private record Ran(int exit, String said) {}

    // Every command is a stand-in and the path holds none, so the line touches nothing.
    private static Ran ranOn(String machine, String line) throws IOException, InterruptedException {
        String standIns =
                """
                PATH=/none
                uname() { echo %s; }
                curl() { echo "fetched $4"; }
                sha256sum() { read -r asked; echo "checked by $* $asked"; }
                mkdir() { :; }
                tar() { echo unpacked; }
                rm() { :; }
                ln() { :; }
                """
                        .formatted(machine);
        Process shell =
                new ProcessBuilder(
                                "/bin/sh",
                                "-c",
                                standIns + line.replaceFirst("^RUN ", "").replace("/bin/*", "/bin"))
                        .redirectErrorStream(true)
                        .start();
        shell.getOutputStream().close();
        String said =
                new String(shell.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertThat(shell.waitFor(10, TimeUnit.SECONDS)).as("the line ends").isTrue();
        return new Ran(shell.exitValue(), said);
    }

    /** Harm prevented: a machine installs the other processor's tool, which does not start. */
    @ParameterizedTest
    @CsvSource({"x86_64, x64, a", "aarch64, arm64, b"})
    void theMachineTheImageIsBuiltOnTakesItsOwnArchive(String machine, String archive, String digit)
            throws IOException, InterruptedException {
        Ran ran = ranOn(machine, ToolLines.install("java", PAIR));

        assertThat(ran.said().lines())
                .as("its address, checked against its own digest, and only then unpacked")
                .containsExactly(
                        "fetched https://github.com/" + archive + ".tgz",
                        "checked by -c - " + digit.repeat(64) + "  /tmp/java.tgz",
                        "unpacked");
        assertThat(ran.exit()).as("the build goes on").isZero();
    }

    @Test
    void aProcessorNoArchiveIsForEndsTheBuildByItsName() throws IOException, InterruptedException {
        Ran ran = ranOn("riscv64", ToolLines.install("java", PAIR));

        assertThat(ran.said())
                .as("nothing fetched")
                .isEqualTo("no archive for the processor riscv64");
        assertThat(ran.exit()).as("the build ends").isNotZero();
    }

    /** Harm prevented: an image without the tool, or a reason that runs as a command. */
    @Test
    void aProcessorWithoutAnArchiveEndsTheBuildWithTheReason()
            throws IOException, InterruptedException {
        ToolArchives x64Alone =
                new ToolArchives(
                        PAIR.x64(), new ToolArchives.Missing("none is named'; echo marker; '"));

        assertThat(ranOn("aarch64", ToolLines.install("java", x64Alone)))
                .as("said as text, and nothing fetched")
                .isEqualTo(new Ran(1, "none is named?; echo marker; ?"));
        assertThat(ranOn("x86_64", ToolLines.install("java", x64Alone)).exit())
                .as("the other installs")
                .isZero();
        assertThat(x64Alone.uneven()).as("the person is told").isTrue();
        assertThat(x64Alone.said("Java %s"))
                .as("before confirming")
                .isEqualTo(
                        "Java 21; on arm64 the image build ends: none is named?; echo marker; ?");
    }

    @Test
    void archivesPackedDifferentlyShareNoLine() {
        ToolArchives mixed =
                new ToolArchives(PAIR.x64(), found("https://github.com/arm64.zip", "b"));

        assertThatThrownBy(() -> ToolLines.unpack("java", mixed))
                .as("one command unpacks both")
                .isInstanceOf(ToolUnavailable.class);
    }
}
