package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a stranger's package is installed, or a manager that refuses the lockfile. */
class WhichManagerTest {
    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root);
    }

    @ParameterizedTest
    @CsvSource({
        "pnpm@11.3.0+sha512.2c40, pnpm 11.3.0",
        "yarn@4.1.0, yarn 4.1.0",
        "nub@0.11.6, nub 0.11.6",
        "npm@12.0.0-rc.1, npm 12.0.0-rc.1",
        "pnpm@10, pnpm 10",
    })
    void theManagerNamedIsTaken(String named, String asked) throws IOException {
        f.write("package.json", "{\"packageManager\": \"" + named + "\"}");

        assertThat(f.found(ManagerNeed.KEY).value()).isEqualTo(asked);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"other@1.0.0", "@nubjs/nub@1.0.0", "pnpm", "", "pnpm@https://x.example/p"})
    void aManagerNotKnownOrNotReadIsUnknownAtItsLine(String named) throws IOException {
        f.write("package.json", "{\n\"packageManager\": \"" + named + "\"}");

        Finding manager = f.found(ManagerNeed.KEY);

        assertThat(manager.unknown()).as("never installed by its bare name").isTrue();
        assertThat(manager.line()).isEqualTo(2);
    }

    @Test
    void devEnginesNamesItWhereNothingElseDoes() throws IOException {
        f.write(
                        "package.json",
                        "{\"devEngines\": {\"packageManager\":"
                                + " [{\"name\": \"pnpm\", \"version\": \"^10.2 || 11\"}]}}")
                .write("yarn.lock", "# yarn lockfile v1\n");

        assertThat(f.found(ManagerNeed.KEY).value()).isEqualTo("pnpm ^10.2 || 11");
    }

    /** Harm prevented: the newest of a manager, which refuses the lockfile there is. */
    @Test
    void aBareNameInDevEnginesTakesItsVersionFromItsOwnLockfile() throws IOException {
        f.write("package.json", "{\"devEngines\": {\"packageManager\": {\"name\": \"pnpm\"}}}")
                .write("pnpm-lock.yaml", "lockfileVersion: '6.0'\n");
        assertThat(f.found(ManagerNeed.KEY).value()).isEqualTo("pnpm 8");

        f.write("package.json", "{\"devEngines\": {\"packageManager\": {\"name\": \"yarn\"}}}");
        assertThat(f.found(ManagerNeed.KEY).value()).as("another's says nothing").isEqualTo("yarn");
    }

    @ParameterizedTest
    @CsvSource({
        "'9.0', '', pnpm >=9",
        "'9.0', '>=10 <12 || 9.1 - 9.5', pnpm >=9 >=10 <12 || >=9 >=9.1 <=9.5",
        "'6.0', '', pnpm 8",
        "'5.4', '', pnpm 7",
    })
    void aLockfileAsksForThePnpmThatWritesItWithinTheEngines(
            String version, String engines, String asked) throws IOException {
        f.write("package.json", "{\"engines\": {\"pnpm\": \"" + engines + "\"}}")
                .write("pnpm-lock.yaml", "lockfileVersion: '" + version + "'\n");

        assertThat(f.found(ManagerNeed.KEY).value()).isEqualTo(asked);
    }

    @ParameterizedTest
    @ValueSource(strings = {"lockfileVersion: '99.0'\n", "a: [\n", ""})
    void aLockfileOfNoKnownVersionLeavesTheManagerUnknown(String lock) throws IOException {
        f.write("package.json", "{}").write("pnpm-lock.yaml", lock);

        assertThat(f.found(ManagerNeed.KEY).unknown()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "4, yarn 2",
        "5, yarn 3.1",
        "6, yarn >=3.2 <4",
        "8, yarn >=4.1 <4.14",
        "9, yarn 4.14",
        "10, yarn >=4.15"
    })
    void aYarnFrom2OnIsKnownByItsLockfilesFormat(String format, String asked) throws IOException {
        f.write("package.json", "{}")
                .write("yarn.lock", "# x\n\n__metadata:\n  version: " + format + "\n");

        assertThat(f.found(ManagerNeed.KEY).value()).isEqualTo(asked);
        assertThat(ManagerNeed.isModernYarn(f.found(ManagerNeed.KEY))).isTrue();
    }

    @Test
    void anyOtherYarnLockfileIsOfTheFirst() throws IOException {
        f.write("package.json", "{}").write("yarn.lock", "# yarn lockfile v1\n");

        assertThat(f.found(ManagerNeed.KEY).value()).isEqualTo("yarn 1");
        assertThat(ManagerNeed.isModernYarn(f.found(ManagerNeed.KEY))).isFalse();
    }

    @Test
    void withoutAnyItIsNodesOwnNpmAndBunIsUnknown() throws IOException {
        f.write("package.json", "{}");
        assertThat(f.found(ManagerNeed.KEY).value()).isEqualTo("npm");

        Files.write(f.checkout.resolve("bun.lockb"), new byte[] {0, 1, 2});
        assertThat(f.found(ManagerNeed.KEY).unknown()).as("no npm in its place").isTrue();
    }
}
