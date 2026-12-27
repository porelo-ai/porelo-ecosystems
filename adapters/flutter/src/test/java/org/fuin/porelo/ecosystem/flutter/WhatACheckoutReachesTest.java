package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.flutter.Fixture.USES_FLUTTER;
import static org.fuin.porelo.ecosystem.flutter.Fixture.pubspec;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Harm prevented: a build is stopped at a host nobody named, or a token stands in a draft. */
class WhatACheckoutReachesTest {
    private static final String TOKEN = "invented-token-of-a-test";
    private static final String SQLITE_HOOK = "hooks:\n  user_defines:\n    sqlite3:\n      ";

    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root);
    }

    @Test
    void hostsOfHostedAndGitDependenciesAreNamed() throws IOException {
        f.file(
                "pubspec.yaml",
                pubspec("^3.4.0")
                        + """
                        dependencies:
                          a:
                            hosted: https://pub.example.org
                            version: ^1.0.0
                          b:
                            git:
                              url: git@git.example.org:x/y.git
                          c:
                            git: https://code.example.org/x/y
                          d:
                            hosted: d
                            version: ^1.0.0
                          e:
                            git: ../e
                        dev_dependencies:
                          g:
                            hosted: {name: g, url: "https://dev.example.org:8443/pub/"}
                        dependency_overrides:
                          h:
                            git: ssh://git@over.example.org:2222/x/y.git
                        """);

        assertThat(f.keys())
                .as("each host once, and none for a name or a folder")
                .containsExactlyInAnyOrder(
                        "dart.version",
                        "host.pub.dev",
                        "host.pub.example.org",
                        "host.git.example.org",
                        "host.code.example.org",
                        "host.dev.example.org",
                        "host.over.example.org");
        assertThat(f.find("host.pub.example.org").line()).as("its line").isEqualTo(6);
    }

    @Test
    void hostsOfTheLockFileAreNamedAndPubsFormerNameIsNot() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0"))
                .file(
                        "pubspec.lock",
                        """
                        packages:
                          old:
                            description:
                              name: old
                              url: "https://pub.dartlang.org"
                            source: hosted
                          deep:
                            description:
                              path: "."
                              ref: HEAD
                              url: "https://git.example.org/deep.git"
                            source: git
                          own:
                            description:
                              name: own
                              url: "https://pub.example.org"
                            source: hosted
                          flutter:
                            description: flutter
                            source: sdk
                        """);

        assertThat(f.keys())
                .as("what only the lock file names")
                .containsExactlyInAnyOrder(
                        "dart.version",
                        "host.pub.dev",
                        "host.git.example.org",
                        "host.pub.example.org");
        assertThat(f.find("host.pub.example.org").line()).as("its line").isEqualTo(16);
    }

    @Test
    void theReleasesSqliteDownloadsFromAreNamedFromItsVersionThreeOn() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0"));
        assertThat(sqliteHosts("sqlite3_web", "3.0.0")).as("without it").isEmpty();
        assertThat(sqliteHosts("sqlite3", "2.9.4")).as("before it had a build hook").isEmpty();

        assertThat(sqliteHosts("sqlite3", "3.0.0"))
                .as("where its hook downloads the library, and where that is redirected")
                .containsExactly(
                        "github.com pubspec.lock:8",
                        "release-assets.githubusercontent.com pubspec.lock:8");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    source: system                             | 0
                    source: process                            | 0
                    source: executable                         | 0
                    source: source                             | 0
                    source: {linux: system, default: sqlite3}  | 0
                    source: {macos: sqlite3, default: system}  | 0
                    source: {linux: sqlite3, default: system}  | 2
                    source: {macos: system}                    | 2
                    source: sqlcipher                          | 2
                    """)
    void sqliteTakenFromElsewhereOnLinuxDownloadsNothing(String source, int hosts)
            throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + SQLITE_HOOK + source + "\n");

        assertThat(sqliteHosts("sqlite3", "3.9.0")).as("hosts with %s", source).hasSize(hosts);
    }

    @Test
    void theServerNamedForSqliteTakesThePlaceOfTheReleases() throws IOException {
        f.file(
                "pubspec.yaml",
                pubspec("^3.4.0")
                        + SQLITE_HOOK
                        + "url_pattern: \"https://files.example.org/$RELEASE_TAG/$FILENAME\"\n");

        assertThat(sqliteHosts("sqlite3", "3.9.0"))
                .as("the project's own server, at its line")
                .containsExactly("files.example.org pubspec.yaml:7");
    }

    @Test
    void aServerForSqliteAtTheReleasesIsRedirectedAsTheyAre() throws IOException {
        f.file(
                "pubspec.yaml",
                pubspec("^3.4.0")
                        + SQLITE_HOOK
                        + "url_pattern: https://github.com/some/copy/$RELEASE_TAG/$FILENAME\n");

        assertThat(sqliteHosts("sqlite3", "3.9.0"))
                .as("both, at the setting's line")
                .containsExactly(
                        "github.com pubspec.yaml:7",
                        "release-assets.githubusercontent.com pubspec.yaml:7");
    }

    @Test
    void aServerForSqliteThatCannotBeReadIsNoted() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + SQLITE_HOOK + "url_pattern: files/$FILENAME\n");

        assertThat(sqliteHosts("sqlite3", "3.9.0")).as("no host is guessed").isEmpty();
        assertThat(f.detect().unplaced())
                .as("the setting, at its line")
                .singleElement()
                .satisfies(
                        one ->
                                assertThat(one.file() + ":" + one.line() + " " + one.note())
                                        .startsWith("pubspec.yaml:7")
                                        .contains("sqlite3", "names no host"));
    }

    private List<String> sqliteHosts(String name, String version) throws IOException {
        f.file(
                "pubspec.lock",
                """
                packages:
                  %1$s:
                    dependency: "direct main"
                    description:
                      name: %1$s
                      url: "https://pub.dev"
                    source: hosted
                    version: "%2$s"
                """
                        .formatted(name, version));
        return f.detect().findings().stream()
                .filter(one -> one.key().startsWith("host.") && !one.value().equals("pub.dev"))
                .map(one -> one.value() + " " + one.file() + ":" + one.line())
                .toList();
    }

    @Test
    void aTokenIsNamedByItsHostAndNeverShown() throws IOException {
        f.file(
                        "pubspec.yaml",
                        pubspec("^3.4.0")
                                + "dependencies:\n  a:\n    hosted: https://pub.example.org\n")
                .tokens(
                        """
                        {"version": 1, "hosted": [
                          {"url": "https://other.example.org", "token": "%1$s"},
                          {"url": "https://pub.example.org", "token": "%1$s"}
                        ]}
                        """
                                .formatted(TOKEN));

        Detection detection = f.detect();
        Finding credential = f.find("credential.pub.example.org");

        assertThat(credential.value()).as("the host alone").isEqualTo("pub.example.org");
        assertThat(credential.origin()).as("the person's").isEqualTo(Finding.Origin.YOURS);
        assertThat(credential.file() + ":" + credential.line())
                .as("where it is kept")
                .isEqualTo(".config/dart/pub-tokens.json:3");
        assertThat(detection.unplaced())
                .as("that it cannot be used yet, at the pubspec's line")
                .singleElement()
                .satisfies(
                        one ->
                                assertThat(one.file() + ":" + one.line() + one.note())
                                        .startsWith("pubspec.yaml:6")
                                        .contains("needs a token"));
        assertThat(detection.toString())
                .as("no token, and no host the checkout does not name")
                .doesNotContain(TOKEN, "other.example.org");
    }

    @Test
    void aTokenIsNamedThoughAGitEntryOfItsHostStandsBefore() throws IOException {
        f.file(
                        "pubspec.yaml",
                        pubspec("^3.4.0")
                                + "dependencies:\n"
                                + "  a:\n    git: https://code.example.org/a.git\n"
                                + "  b:\n    hosted: https://code.example.org/pub\n")
                .tokens(
                        "{\"hosted\": [{\"url\": \"https://code.example.org/pub\","
                                + " \"token\": \"%s\"}]}".formatted(TOKEN));

        assertThat(f.keys()).as("the token").contains("credential.code.example.org");
        assertThat(f.detect().unplaced())
                .as("at the hosted entry")
                .singleElement()
                .satisfies(one -> assertThat(one.line()).isEqualTo(8));
    }

    @Test
    void theOverridesFileTakesThePlaceOfThePubspecsOverrides() throws IOException {
        f.file(
                        "pubspec.yaml",
                        pubspec("^3.4.0")
                                + "dependency_overrides:\n"
                                + "  a:\n    git: https://before.example.org/a.git\n")
                .file(
                        "pubspec_overrides.yaml",
                        "dependency_overrides:\n"
                                + "  a:\n    git: https://after.example.org/a.git\n"
                                + "  flutter_test:\n    sdk: flutter\n");

        assertThat(f.keys())
                .as("as pub reads the two")
                .contains("host.after.example.org", "flutter.version")
                .doesNotContain("host.before.example.org");
        assertThat(f.find("host.after.example.org").file())
                .as("its file")
                .isEqualTo("pubspec_overrides.yaml");
    }

    @Test
    void aSecretInAnAddressIsNeverShown() throws IOException {
        f.file(
                "pubspec.yaml",
                pubspec("^3.4.0")
                        + "dependencies:\n"
                        + "  a:\n    hosted: https://me:%s@pub.example.org/?t=%s\n"
                                .formatted(TOKEN, TOKEN)
                        + "  b:\n    git: https://%s@git.example.org/b.git\n".formatted(TOKEN)
                        + "  c:\n    git: https://%s@bad host/c.git\n".formatted(TOKEN));

        Detection detection = f.detect();

        assertThat(detection.findings())
                .as("the hosts")
                .extracting(Finding::value)
                .contains("pub.example.org", "git.example.org");
        assertThat(detection.unplaced()).as("the one not understood").hasSize(1);
        assertThat(detection.toString()).as("neither user nor query").doesNotContain(TOKEN);
    }

    @Test
    void aLinuxFolderAsksForTheDesktopPackages() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER);
        assertThat(f.keys()).as("without one").noneMatch(key -> key.startsWith("package."));

        f.file("example/pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER)
                .file("example/linux/CMakeLists.txt", "");

        assertThat(f.keys())
                .as("what a desktop build compiles with")
                .contains(
                        "package.libgtk-3-dev",
                        "package.clang",
                        "package.cmake",
                        "package.ninja-build",
                        "package.pkg-config");
    }

    @Test
    void anAndroidFolderIsNotedOnceSinceItsSdkIsNotInstalled() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER)
                .file("android/build.gradle", "")
                .file("example/pubspec.yaml", pubspec("^3.4.0") + USES_FLUTTER)
                .file("example/android/build.gradle.kts", "");

        assertThat(f.detect().unplaced())
                .as("said once for the checkout")
                .singleElement()
                .satisfies(one -> assertThat(one.note()).contains("Android SDK"));
    }

    private List<String> hostsAsking(String pubspec) throws IOException {
        f.file("pubspec.yaml", pubspec);
        return hosts();
    }

    private List<String> hosts() {
        return f.detect().findings().stream()
                .filter(one -> one.key().startsWith("host.") && !one.value().equals("pub.dev"))
                .map(one -> one.value() + " " + one.file() + ":" + one.line())
                .toList();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    sqflite_common_ffi: ^2.4.0           | 2
                    sqflite_common_ffi: ^2.3.4+4         | 2
                    sqflite_common_ffi: '>=2.0.0 <2.4.0' | 0
                    sqflite_common_ffi: 2.3.6            | 0
                    sqflite_common_ffi:                  | 2
                    sqflite_common_ffi: any              | 2
                    sqlite3: ^2.9.0                      | 0
                    sqlite3: '>=2.4.0 <4.0.0'            | 2
                    drift: {version: ^2.32.0}            | 2
                    drift_flutter: ^0.2.0                | 0
                    drift: {path: ../drift}              | 0
                    sqflite: ^2.4.0                      | 0
                    """)
    void withoutALockFileTheRangeOfAPackageTellsWhetherSqliteIsDownloaded(String one, int hosts)
            throws IOException {
        List<String> found = hostsAsking(pubspec("^3.4.0") + "dev_dependencies:\n  " + one + "\n");

        assertThat(found)
                .as("hosts with %s, at its line", one)
                .isEqualTo(
                        hosts == 0
                                ? List.of()
                                : List.of(
                                        "github.com pubspec.yaml:5",
                                        "release-assets.githubusercontent.com pubspec.yaml:5"));
        assertThat(f.detect().unplaced()).as("nothing went unread").isEmpty();
    }

    @Test
    void anOverrideTellsTheVersionInThePlaceOfTheRange() throws IOException {
        assertThat(
                        hostsAsking(
                                pubspec("^3.4.0")
                                        + "dependencies:\n  drift: ^2.32.0\n"
                                        + "dependency_overrides:\n  drift: 2.20.0\n"))
                .as("the version pub takes has none")
                .isEmpty();
    }

    @Test
    void theSettingsForSqliteCountWithoutALockFileToo() throws IOException {
        String asks = pubspec("^3.4.0") + "dependencies:\n  drift: ^2.32.0\n" + SQLITE_HOOK;

        assertThat(hostsAsking(asks + "source: system\n")).as("the system's own").isEmpty();
        assertThat(hostsAsking(asks + "url_pattern: https://files.example.org/$FILENAME\n"))
                .as("the project's own server")
                .containsExactly("files.example.org pubspec.yaml:9");
    }

    @Test
    void aRangeThatCannotBeReadIsNoted() throws IOException {
        for (String range : List.of("two", "{git: https://github.com/simolus3/drift.git}")) {
            f.file("pubspec.yaml", pubspec("^3.4.0") + "dependencies:\n  drift: " + range + "\n");

            assertThat(f.detect().unplaced())
                    .as("drift: %s", range)
                    .singleElement()
                    .satisfies(one -> assertThat(one.line()).as("its line").isEqualTo(5))
                    .satisfies(one -> assertThat(one.note()).contains("drift", "sqlite3"));
        }
    }

    /** Harm prevented: hosts are opened for a version the workspace's lock file rules out. */
    @Test
    void aWorkspacesLockFileAndSettingsCountForItsPackages() throws IOException {
        String workspace = pubspec("^3.6.0") + "workspace:\n  - packages/a\n";
        f.file("pubspec.yaml", workspace)
                .file(
                        "packages/a/pubspec.yaml",
                        pubspec("^3.6.0")
                                + "resolution: workspace\ndependencies:\n  drift: ^2.20.0\n");
        assertThat(hosts())
                .as("without a lock file, at the package's line")
                .containsExactly(
                        "github.com packages/a/pubspec.yaml:6",
                        "release-assets.githubusercontent.com packages/a/pubspec.yaml:6");

        f.file("pubspec.yaml", workspace + SQLITE_HOOK + "source: system\n");
        assertThat(hosts()).as("the root's settings").isEmpty();

        f.file("pubspec.yaml", workspace)
                .file("pubspec.lock", "packages:\n  sqlite3:\n    version: \"2.9.4\"\n");
        assertThat(hosts()).as("the root's lock file").isEmpty();
    }

    /** Harm prevented: hosts are opened for a version an override of the workspace's rules out. */
    @Test
    void anOverrideAnywhereInAWorkspaceCountsForAllItsPackages() throws IOException {
        String drift = "resolution: workspace\ndependencies:\n  drift: ^2.32.0\n";
        for (String override : List.of("drift: 2.20.0", "sqlite3: 2.9.4")) {
            f.file(
                            "pubspec.yaml",
                            pubspec("^3.6.0")
                                    + "workspace:\n  - packages/a\ndependency_overrides:\n  "
                                    + override
                                    + "\n")
                    .file("packages/a/pubspec.yaml", pubspec("^3.6.0") + drift);

            assertThat(hosts()).as("with %s at the root", override).isEmpty();
        }
    }
}
