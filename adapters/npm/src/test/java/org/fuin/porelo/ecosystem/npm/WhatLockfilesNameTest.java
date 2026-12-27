package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: an installation stops at a host or a compiler the lockfile told of. */
class WhatLockfilesNameTest {
    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root).write("package.json", "{}");
    }

    private List<String> keys() {
        return f.detect().findings().stream().map(Finding::key).toList();
    }

    @Test
    void npmsNamesHostsAddonsAndScripts() throws IOException {
        f.write("package-lock.json", Fixture.LOCK);

        Detection answer = f.detect();

        assertThat(keys()).contains("host.github.com", "host.codeload.github.com", "package.g++");
        assertThat(f.found("package.g++").line()).isEqualTo(3);
        assertThat(answer.unplaced())
                .singleElement()
                .satisfies(note -> assertThat(note.line()).isEqualTo(6))
                .satisfies(note -> assertThat(note.note()).startsWith("@s/x runs a script"));
    }

    @Test
    void npmsFirstFormNestsItsPackages() throws IOException {
        f.write(
                "package-lock.json",
                """
                {"lockfileVersion": 1, "dependencies": {
                  "a": {"version": "1.0.0", "dependencies": {
                    "node-gyp": {"version": "git+https://git.example/node-gyp.git#1"}}}}}
                """);

        assertThat(keys()).contains("host.git.example", "package.g++");
    }

    /** Harm prevented: a compiler and notes for what no installation runs. */
    @Test
    void whatIsBundledOrOfAnotherSystemCountsForNothing() throws IOException {
        f.write(
                "package-lock.json",
                """
                {"packages": {
                  "node_modules/npm/node_modules/node-gyp": {"inBundle": true},
                  "node_modules/own": {"resolved": "packages/own", "link": true},
                  "node_modules/fsevents": {"hasInstallScript": true, "os": ["darwin"]},
                  "node_modules/w": {"hasInstallScript": true, "os": ["!linux"]}}}
                """);

        assertThat(keys()).doesNotContain("package.g++");
        assertThat(f.detect().unplaced()).isEmpty();
    }

    @Test
    void pnpmsNamesArchivesRepositoriesAndScripts() throws IOException {
        f.write(
                "pnpm-lock.yaml",
                """
                lockfileVersion: '9.0'
                packages:
                  '@s/x@1.0.0':
                    resolution: {integrity: sha512-x, tarball: https://files.example/x.tgz}
                  y@https://codeload.github.com/o/y/tar.gz/abc:
                    resolution: {tarball: https://codeload.github.com/o/y/tar.gz/abc}
                  z@1.0.0:
                    resolution: {type: git, repo: 'git@git.example:o/z.git', commit: abc}
                  local@file:local.tgz:
                    resolution: {integrity: sha512-x, tarball: file:local.tgz}
                  electron@30.0.0:
                    requiresBuild: true
                  other@1.0.0:
                    requiresBuild: true
                """);

        assertThat(keys())
                .contains(
                        "host.files.example",
                        "host.codeload.github.com",
                        "host.git.example",
                        "host.release-assets.githubusercontent.com")
                .noneMatch(key -> key.startsWith("unknown."));
        assertThat(f.detect().unplaced())
                .singleElement()
                .satisfies(note -> assertThat(note.line()).isEqualTo(13));
    }

    /** Harm prevented: a project of pnpm 11 or 12 gets no pnpm at all, and none of its hosts. */
    @Test
    void pnpmsOwnDocumentBeforeTheProjectsIsPassedByAndTheLinesStay() throws IOException {
        f.write(
                "pnpm-lock.yaml",
                """
                ---
                lockfileVersion: '9.0'
                importers:
                  .:
                    packageManagerDependencies:
                      pnpm: {specifier: 12.30.1, version: 12.30.1}
                packages:
                  electron@1.0.0:
                    resolution: {integrity: sha512-x}

                ---
                lockfileVersion: '9.0'
                packages:
                  x@1.0.0:
                    resolution: {tarball: https://files.example/x.tgz}
                """);

        assertThat(f.found(ManagerNeed.KEY).value()).isEqualTo("pnpm >=9");
        assertThat(f.found(ManagerNeed.KEY).line()).isEqualTo(12);
        assertThat(f.found("host.files.example").line()).isEqualTo(15);
        assertThat(keys()).as("no package of the project's").doesNotContain("host.github.com");
        assertThat(f.detect().unplaced()).isEmpty();
    }

    /** Harm prevented: a rule opens a host the build never asks, or one it asks is missing. */
    @Test
    void onlyNpmTakesWhatWasResolvedAtItsOwnRegistryFromTheOneSet() throws IOException {
        f.home(".npmrc", "registry=https://mine.example/\n")
                .write(
                        "package-lock.json",
                        "{\"packages\": {\"node_modules/x\": {\"resolved\":"
                                + " \"https://registry.npmjs.org/x/-/x-1.0.0.tgz\"}}}");
        assertThat(keys()).contains("host.mine.example").doesNotContain("host.registry.npmjs.org");

        f.write("package.json", "{\"packageManager\": \"nub@0.11.8\"}");
        assertThat(keys()).contains("host.mine.example", "host.registry.npmjs.org");
    }

    @Test
    void theOlderKeysOfPnpmNameTheirPackageToo() throws IOException {
        f.write("pnpm-lock.yaml", "lockfileVersion: 5.4\npackages:\n  /cypress/9.0.0_x: {}\n");
        assertThat(keys()).contains("host.download.cypress.io");

        f.write(
                "pnpm-lock.yaml",
                "lockfileVersion: '6.0'\npackages:\n  /puppeteer@9.0.0(x@1): {}\n");
        assertThat(keys()).contains("host.storage.googleapis.com");
    }

    @Test
    void bothFormsOfYarnsNameTheirPackages() throws IOException {
        f.write(
                "yarn.lock",
                """
                # yarn lockfile v1


                "@s/x@^1.0.0", "@s/x@^1.1.0":
                  version "1.1.0"
                  resolved "https://registry.example/@s/x/-/x-1.1.0.tgz#abc"

                node-addon-api@^8.0.0:
                  version "8.0.0"
                """);
        assertThat(keys()).contains("host.registry.example", "package.g++");
        assertThat(f.found("host.registry.example").line()).isEqualTo(6);

        f.write(
                "yarn.lock",
                """
                __metadata:
                  version: 8

                "x@https://github.com/o/x.git":
                  version: 1.0.0
                  resolution: "x@https://github.com/o/x.git#commit=abc"

                "y@npm:^1.0.0":
                  resolution: "y@npm:1.0.0::__archiveUrl=https%3A%2F%2Ffiles.example%2Fy.tgz"

                "node-gyp@npm:latest":
                  resolution: "node-gyp@npm:11.0.0"
                """);
        assertThat(keys())
                .contains("host.github.com", "host.files.example", "package.g++")
                .doesNotContain("host.registry.example");
    }

    @Test
    void scriptsTurnedOffFetchNothing() throws IOException {
        f.write(".npmrc", "ignore-scripts=true\n")
                .write(
                        "package-lock.json",
                        "{\"packages\": {\"node_modules/cypress\": {\"hasInstallScript\": true},"
                                + "\"node_modules/x\": {\"hasInstallScript\": true}}}");

        assertThat(keys()).doesNotContain("host.download.cypress.io");
        assertThat(f.detect().unplaced()).isEmpty();
    }

    @Test
    void theScriptsTheManifestAllowsCountWithoutALockfileAndOneItRefusesRunsNothing()
            throws IOException {
        f.write(
                "package.json",
                """
                {"allowScripts": {
                  "cypress": false,
                  "re2@1.27.3": true,
                  "@s/other": true}}
                """);

        assertThat(keys())
                .contains("host.github.com", "host.release-assets.githubusercontent.com")
                .doesNotContain("host.download.cypress.io");
        assertThat(f.found("host.github.com").line()).isEqualTo(3);
        assertThat(f.detect().unplaced())
                .singleElement()
                .satisfies(note -> assertThat(note.line()).isEqualTo(4));

        f.write("package-lock.json", "{\"packages\": {\"node_modules/cypress\": {}}}");
        assertThat(keys()).as("the lockfile only names it").doesNotContain("host.cdn.cypress.io");
    }

    @Test
    void withoutALockfileTheManifestOrTheCheckoutItselfTellsOfAnAddonOrAScript()
            throws IOException {
        f.write("package.json", "{\"devDependencies\": {\n\"node-gyp\": \"^13\"}}");
        assertThat(f.found("package.g++").line()).isEqualTo(2);
        assertThat(f.detect().unplaced()).as("a name alone tells of no script").isEmpty();

        f.write("package.json", "{\"devDependencies\": {\n\"sqlite3\": \"^5\"}}");
        assertThat(f.found("host.release-assets.githubusercontent.com").line()).isEqualTo(2);

        f.write("package.json", "{}").write("binding.gyp", "{}");
        assertThat(f.found("package.g++").file()).isEqualTo("binding.gyp");
    }

    /** Harm prevented: one broken file, and the person gets no answer at all. */
    @ParameterizedTest
    @ValueSource(strings = {"package-lock.json", "pnpm-lock.yaml"})
    void aBrokenLockfileIsSaidAndTheRestIsAnswered(String name) throws IOException {
        f.write(name, "{ \"packages\": [ \u0000");

        assertThat(f.detect().unplaced())
                .singleElement()
                .satisfies(note -> assertThat(note.file()).isEqualTo(name));
        assertThat(keys()).contains("host.registry.npmjs.org");
    }

    static Stream<Arguments> whetherYarnRunsPuppeteersScript() {
        String off = "enableScripts: false\n";
        String on = "enableScripts: true\n";
        return Stream.of(
                Arguments.of("turned off", "4.13.0", off, "", "", false),
                Arguments.of("but on for it", "4.13.0", off, "", "\"puppeteer\": true", true),
                Arguments.of(
                        "on for a version", "4.13.0", off, "", "\"puppeteer@24.1.0\": true", true),
                Arguments.of("off by default", "4.14.0", "", "", "", false),
                Arguments.of("turned on", "4.14.0", on, "", "", true),
                Arguments.of(
                        "set by a variable",
                        "4.14.0",
                        "enableScripts: \"${X:-true}\"\n",
                        "",
                        "",
                        true),
                Arguments.of("off at home alone", "4.13.0", "", off, "", true),
                Arguments.of("off for it", "4.13.0", on, "", "\"puppeteer\": false", false),
                Arguments.of(
                        "off for a version", "4.13.0", "", "", "\"puppeteer@1.0.0\": false", true),
                Arguments.of(
                        "Yarn 1 reads neither", "1.22.22", off, "", "\"puppeteer\": false", true));
    }

    /**
     * Harm prevented: a host is opened for a script that never runs, or missing for one that does.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("whetherYarnRunsPuppeteersScript")
    void aHostOfAnInstallScriptIsNamedWhereYarnRunsIt(
            String what, String yarn, String ours, String homes, String built, boolean named)
            throws IOException {
        f.write(
                        "package.json",
                        "{\"packageManager\": \"yarn@%s\", \"dependenciesMeta\": {%s}}"
                                .formatted(
                                        yarn, built.replaceFirst(": (\\w+)$", ": {\"built\": $1}")))
                .write(".yarnrc.yml", ours)
                .home(".yarnrc.yml", homes)
                .write(
                        "yarn.lock",
                        """
                        __metadata:
                          version: 8

                        "puppeteer@npm:^24.0.0":
                          resolution: "puppeteer@npm:24.1.0"
                        """);

        assertThat(keys().contains("host.storage.googleapis.com")).as(what).isEqualTo(named);
    }
}
