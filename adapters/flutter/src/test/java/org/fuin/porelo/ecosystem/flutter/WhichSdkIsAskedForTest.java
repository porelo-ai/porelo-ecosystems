package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.flutter.Fixture.USES_FLUTTER;
import static org.fuin.porelo.ecosystem.flutter.Fixture.pubspec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a task gets the wrong SDK, or one that some package of the checkout refuses. */
class WhichSdkIsAskedForTest {
    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root);
    }

    @Test
    void aPureDartPackageAsksForNoFlutter() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0"));

        assertThat(f.keys())
                .as("all a Dart package asks for")
                .containsExactlyInAnyOrder("dart.version", "host.pub.dev");
    }

    @Test
    void aWorkspaceWhoseRootNamesNoFlutterAsksForItWhenAMemberDoes() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + "workspace:\n  - packages/one\n")
                .file("packages/one/pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER);

        Finding flutter = f.find("flutter.version");

        assertThat(flutter.value()).as("no file names its version").isEqualTo("any");
        assertThat(flutter.file() + ":" + flutter.line())
                .as("the member's dependency")
                .isEqualTo("packages/one/pubspec.yaml:5");
    }

    @Test
    void theStrictestPackageOfAWorkspaceIsNamedAtItsLine() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + "workspace:\n  - packages/*\n")
                .file("packages/one/pubspec.yaml", pubspec("^3.8.0"))
                .file("packages/two/pubspec.yaml", pubspec(">=3.5.0 <4.0.0"))
                .file("fixtures/old/pubspec.yaml", pubspec("^2.1.0"));

        Finding dart = f.find("dart.version");

        assertThat(dart.value()).as("what all members allow").isEqualTo(">=3.8.0 <4.0.0");
        assertThat(dart.file() + ":" + dart.line())
                .as("the member that asks the most")
                .isEqualTo("packages/one/pubspec.yaml:3");
    }

    @Test
    void anExampleIsReadBesideItsPackage() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0"))
                .file("example/pubspec.yaml", pubspec("^3.8.0") + USES_FLUTTER);

        assertThat(f.keys()).as("pub resolves the example too").contains("flutter.version");
    }

    @Test
    void packagesAreFoundThroughMelosWithoutWhatItIgnores() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.0.0"))
                .file("packages/one/pubspec.yaml", pubspec("^3.8.0"))
                .file("packages/two/pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER);
        assertThat(f.keys()).as("nothing names them").doesNotContain("flutter.version");

        f.file("melos.yaml", "packages:\n  - packages/**\nignore:\n  - packages/two\n");

        assertThat(f.keys()).as("the ignored one").doesNotContain("flutter.version");
        assertThat(f.find("dart.version").value())
                .as("the one melos names")
                .isEqualTo(">=3.8.0 <4.0.0");
    }

    @Test
    void withNoPubspecAtTheRootEveryPackageBelowIsRead() throws IOException {
        f.file("app/pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER)
                .file("common/pubspec.yaml", pubspec("^3.8.0"));

        assertThat(f.keys()).as("the application's").contains("flutter.version");
        assertThat(f.find("dart.version").file())
                .as("the strictest")
                .isEqualTo("common/pubspec.yaml");
    }

    @Test
    void constraintsNoVersionMeetsAreUnknownAndNameBothLines() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + "workspace: [one]\n")
                .file("one/pubspec.yaml", pubspec(">=3.0.0 <3.2.0"));

        Finding dart = f.find("dart.version");

        assertThat(dart.unknown()).as("nothing meets both").isTrue();
        assertThat(dart.file() + ":" + dart.line() + " " + dart.note())
                .as("both places")
                .startsWith("one/pubspec.yaml:3 ")
                .contains(">=3.4.0 <4.0.0 at pubspec.yaml:3");
    }

    @Test
    void aConstraintThatCannotBeReadIsUnknownAtItsLine() throws IOException {
        f.file("pubspec.yaml", pubspec("${sdk}"));

        Finding dart = f.find("dart.version");

        assertThat(dart.unknown()).as("never guessed").isTrue();
        assertThat(dart.line()).as("where it stands").isEqualTo(3);
    }

    @Test
    void anExactPinForFvmWinsOverARange() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + "  flutter: '>=3.24.0'\n")
                .file(".fvmrc", "{\n  \"flutter\": \"3.24.0\"\n}\n");

        Finding flutter = f.find("flutter.version");

        assertThat(flutter.value()).as("the pin").isEqualTo("3.24.0");
        assertThat(flutter.file() + ":" + flutter.line()).as("its line").isEqualTo(".fvmrc:2");
    }

    @Test
    void aPinThePackagesRefuseIsUnknown() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + "  flutter: '>=3.27.0'\n")
                .file(".fvmrc", "{\"flutter\": \"3.24.0\"}");

        assertThat(f.find("flutter.version").unknown()).as("the two contradict").isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "flutter 3.24.0-stable, 3.24.0",
        "flutter 3.24.0 # ours, 3.24.0",
        "flutter stable, any",
        "flutter 3.24.0-0.2.pre-beta, ''",
        "flutter master, ''",
    })
    void aPinForAsdfIsReadAndAPreReleaseIsUnknown(String line, String value) throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER)
                .file(".tool-versions", "nodejs 24.0.0\n" + line + "\n");

        Finding flutter = f.find("flutter.version");

        assertThat(flutter.value()).as(line).isEqualTo(value);
        assertThat(flutter.unknown()).as("no stable release named").isEqualTo(value.isEmpty());
        assertThat(flutter.file() + ":" + flutter.line())
                .as("its line")
                .isEqualTo(".tool-versions:2");
    }

    @Test
    void aPinOfDartCountsForDartAlone() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0")).file(".tool-versions", "dart 3.9.0\n");
        assertThat(f.find("dart.version").value()).as("Dart alone").isEqualTo("3.9.0");

        f.file("pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER);
        assertThat(f.find("dart.version").value())
                .as("Flutter brings its own Dart")
                .isEqualTo(">=3.4.0 <4.0.0");
    }

    @ParameterizedTest
    @CsvSource({
        "^3.4.0, >=1.17.0 <2.0.0, >=1.17.0",
        "^3.8.0, <3.20.0, any",
        "^3.9.0, >=3.35.0 <3.41.0, >=3.35.0 <3.41.0",
        "^3.4.0, 3.24.0, 3.24.0",
    })
    void anUpperBoundOfFlutterCountsFromDart39OnAsPubReadsIt(
            String dart, String flutter, String asked) throws IOException {
        f.file("pubspec.yaml", pubspec(dart) + "  flutter: '" + flutter + "'\n");

        assertThat(f.find("flutter.version").value())
                .as(flutter + " beside Dart " + dart)
                .isEqualTo(asked);
    }

    @ParameterizedTest
    @ValueSource(strings = {"packages/build", "target", "a/b/c/d/e/f/g/h/i"})
    void aListedMemberIsReadWhereverItLies(String member) throws IOException {
        f.file("pubspec.yaml", pubspec("^3.5.0") + "workspace:\n  - " + member + "\n")
                .file(member + "/pubspec.yaml", pubspec("^3.8.0") + USES_FLUTTER);

        assertThat(f.keys()).as("what the member needs").contains("flutter.version");
        assertThat(f.find("dart.version").file()).as("and asks").startsWith(member);
    }

    @Test
    void aGlobReachesAFolderCalledBuild() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.5.0"))
                .file("melos.yaml", "packages: ['packages/**']\n")
                .file("packages/tools/build/pubspec.yaml", pubspec("^3.8.0") + USES_FLUTTER);

        assertThat(f.keys()).as("melos skips none by that name").contains("flutter.version");
    }

    @ParameterizedTest
    @ValueSource(strings = {"packages/gone", "../beside"})
    void aListedMemberThatIsNotReadIsNoted(String member) throws IOException {
        f.file("pubspec.yaml", pubspec("^3.5.0") + "workspace:\n  - " + member + "\n")
                .file("../beside/pubspec.yaml", pubspec("^3.8.0"));

        assertThat(f.detect().unplaced())
                .as("at the line that lists it")
                .singleElement()
                .satisfies(
                        one ->
                                assertThat(one.file() + ":" + one.line())
                                        .isEqualTo("pubspec.yaml:5"));
    }

    @Test
    void aFolderThatCannotBeEnteredIsNoted() throws IOException {
        f.file("app/pubspec.yaml", pubspec("^3.4.0"))
                .file("closed/pubspec.yaml", pubspec("^3.8.0"));
        Path closed = f.checkout.resolve("closed");
        Files.setPosixFilePermissions(closed, Set.of());
        try {
            assertThat(f.detect().unplaced())
                    .as("a package may lie in it")
                    .singleElement()
                    .satisfies(one -> assertThat(one.file()).isEqualTo("closed"));
        } finally {
            Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void melosIsHonoredWithoutAPubspecAtTheRoot() throws IOException {
        f.file("melos.yaml", "packages:\n  - packages/**\nignore:\n  - packages/two\n")
                .file("packages/one/pubspec.yaml", pubspec("^3.4.0"))
                .file("packages/two/pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER)
                .file("old/pubspec.yaml", pubspec(">=2.0.0 <2.12.0"));

        assertThat(f.keys()).as("the ignored one").doesNotContain("flutter.version");
        assertThat(f.find("dart.version").value())
                .as("without the one not listed")
                .isEqualTo(">=3.4.0 <4.0.0");
    }

    @Test
    void aTemplateBesideTheOthersIsNotedAndTheyStillAnswer() throws IOException {
        f.file("app/pubspec.yaml", pubspec("^3.4.0"))
                .file("template/pubspec.yaml", pubspec("{{sdk}}"));

        assertThat(f.find("dart.version").value())
                .as("what the others agree on")
                .isEqualTo(">=3.4.0 <4.0.0");
        assertThat(f.detect().unplaced())
                .as("the template at its line")
                .singleElement()
                .satisfies(
                        one ->
                                assertThat(one.file() + ":" + one.line())
                                        .isEqualTo("template/pubspec.yaml:3"));
    }

    @Test
    void fvmsFormerFileIsReadWhereTheNewOneIsMissing() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER)
                .file(".fvm/fvm_config.json", "{\n  \"flutterSdkVersion\": \"3.24.0\"\n}\n");
        Finding former = f.find("flutter.version");
        assertThat(former.value() + " " + former.file() + ":" + former.line())
                .as("the former file's pin")
                .isEqualTo("3.24.0 .fvm/fvm_config.json:2");

        f.file(".fvmrc", "{\"flutter\": \"3.27.0\"}");
        assertThat(f.find("flutter.version").value()).as("the new one wins").isEqualTo("3.27.0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"flutter\": 3}"})
    void aBrokenPinFileNeverStopsTheAnswer(String content) throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER).file(".fvmrc", content);

        assertThat(f.keys()).as("still answered").contains("host.pub.dev");
        assertThat(f.find("flutter.version").unknown()).as("what it pins").isTrue();
    }
}
