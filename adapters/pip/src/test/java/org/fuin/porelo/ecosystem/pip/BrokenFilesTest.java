package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: one broken or huge file ends or hangs the whole answer, or passes unsaid. */
@Timeout(20)
class BrokenFilesTest {
    private static final int LARGE = 1024 * 1024;

    @TempDir Path root;
    private Checkout c;

    @BeforeEach
    void checkout() throws IOException {
        c = new Checkout(root);
    }

    @Test
    void aBrokenProjectFileIsNamedWithItsLineAndNotWhatItHolds() throws IOException {
        c.write("pyproject.toml", "[project]\nname = invented-secret\n");

        assertThat(c.leftOutAt("pyproject.toml"))
                .as("where it breaks")
                .singleElement()
                .satisfies(one -> assertThat(one.line()).isEqualTo(2))
                .extracting(Unplaced::note)
                .asString()
                .doesNotContain("invented");
        assertThat(c.keys()).as("the rest is answered").contains("host.pypi.org");
    }

    @Test
    void aDeeplyNestedProjectFileIsNamed() throws IOException {
        c.write("pyproject.toml", "a = " + "[".repeat(LARGE / 4));

        assertThat(c.leftOutAt("pyproject.toml")).as("said, not crashed").hasSize(1);
    }

    @Test
    void aDeeplyDottedNameEndsNoAnswer() throws IOException {
        c.write("pyproject.toml", "[tool.uv" + ".a".repeat(5_000) + "]\nurl = \"https://x.org\"\n");

        assertThat(c.keys()).as("answered").contains("host.pypi.org");
    }

    @Test
    void aFileLargerThanWhatIsReadIsNamed() throws IOException {
        c.write("requirements.txt", "#".repeat(LARGE + 1));

        assertThat(c.leftOutAt("requirements.txt")).as("said, not passed by").hasSize(1);
    }

    @Test
    void valuesOfTheWrongKindAreTakenForNone() throws IOException {
        c.write("pyproject.toml", "tool = 1\nproject = [\"x\"]\nbuild-system = { requires = 3 }\n")
                .write(".python-version", "3.99999999999\n")
                .write("setup.cfg", "= x\n[\nbroken\n[options]\npython_requires\n")
                .write("Pipfile.lock", "{\"_meta\": 7}")
                .write("requirements.txt", "-r \0\n-r\n--index-url\n-i https://\n");

        assertThat(c.keys()).as("the rest is answered").contains("host.pypi.org", "python.asked");
    }

    @Test
    void aLongRunOfBlanksDoesNotHoldTheAnswerUp() throws IOException {
        c.write("requirements.txt", "a" + " ".repeat(LARGE / 2) + "b\n");

        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThat(c.keys()).as("answered").contains("host.pypi.org"));
    }
}
