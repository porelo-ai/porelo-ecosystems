package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Answers shaped as each vendor's were measured. */
class JdkDownloadsTest {
    private static final String SHA256 =
            "d7f5d5cf865a2902b70ff549b97586a7d3f234e016f041ab447ea740c7d66d1c";
    private static final String SHA512 = "a".repeat(128);
    private static final String DIST =
            "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/";

    private final Map<String, String> answers = new HashMap<>();
    private final JdkDownloads tools =
            new JdkDownloads(
                    (route, uri) -> {
                        assertThat(uri.getPath())
                                .as("the route named for it")
                                .matches(route.template().replaceAll("\\{[^}]+}", "[^/]+"));
                        String answer = answers.get(uri.toString());
                        if (answer == null) {
                            throw new IOException("no such answer: " + uri);
                        }
                        return answer;
                    });

    private void temurinAnswers(int major, String json) {
        answers.put(
                "https://api.adoptium.net/v3/assets/latest/"
                        + major
                        + "/hotspot?image_type=jdk&os=linux&vendor=eclipse",
                json);
    }

    private static String temurin(String version, String link, String checksum) {
        return "[" + row("x64", version, link, checksum) + "]";
    }

    // Adoptium's semver folds a fourth part into its build number; openjdk_version keeps it.
    private static String row(String processor, String version, String link, String checksum) {
        return """
                {"binary":{"architecture":"%s","package":{"checksum":"%s","link":"%s"}},
                  "version":{"openjdk_version":"%s","semver":"%s"}}
                """
                .formatted(processor, checksum, link, version, version);
    }

    private static ToolDownload x64(ToolArchives tool) {
        return ((ToolArchives.Found) tool.x64()).tool();
    }

    private static ToolDownload arm64(ToolArchives tool) {
        return ((ToolArchives.Found) tool.arm64()).tool();
    }

    /** Harm prevented: a build gets another JDK than asked, or none, or one it cannot check. */
    @Nested
    class Temurin {
        @Test
        void theVendorsRowGivesVersionAddressAndDigest() {
            String link = "https://github.com/adoptium/temurin21-binaries/jdk.tar.gz";
            temurinAnswers(21, temurin("21.0.13+9-LTS", link, SHA256));

            assertThat(x64(tools.temurin(21)))
                    .as("exactly what the vendor names")
                    .isEqualTo(new ToolDownload("21.0.13+9-LTS", link, SHA256, JdkDownloads.HOSTS));
        }

        private static final String LINK_ARM = "https://github.com/adoptium/arm64.tar.gz";
        private static final String LINK_X86 = "https://github.com/adoptium/x64.tar.gz";

        /** Harm prevented: a machine gets the other's archive, or waits for the other's release. */
        @Test
        void eachProcessorGetsItsOwnNewest() {
            temurinAnswers(
                    21,
                    "["
                            + row("riscv64", "21.0.15+1-LTS", LINK_X86 + ".x", SHA256)
                            + ","
                            + row("aarch64", "21.0.13+9-LTS", LINK_ARM, "b".repeat(64))
                            + ","
                            + row("x64", "21.0.14+7-LTS", LINK_X86, SHA256)
                            + "]");

            ToolArchives both = tools.temurin(21);

            assertThat(x64(both))
                    .as("x86-64's own row, wherever it stands")
                    .isEqualTo(
                            new ToolDownload(
                                    "21.0.14+7-LTS", LINK_X86, SHA256, JdkDownloads.HOSTS));
            assertThat(arm64(both))
                    .as("arm64's own, with its own digest")
                    .isEqualTo(
                            new ToolDownload(
                                    "21.0.13+9-LTS", LINK_ARM, "b".repeat(64), JdkDownloads.HOSTS));
            assertThat(both.said("Temurin %s for Java 21"))
                    .as("the person reads that they differ")
                    .isEqualTo(
                            "Temurin 21.0.14+7-LTS on x86-64 and 21.0.13+9-LTS on arm64 for Java 21");
        }

        @Test
        void aProcessorTheVendorListsNoneForHasTheReason() {
            temurinAnswers(21, temurin("21.0.14+7-LTS", LINK_X86, SHA256));

            assertThat(tools.temurin(21).arm64())
                    .as("none is put in its place")
                    .isEqualTo(new ToolArchives.Missing("Temurin names no JDK 21 for arm64"));
        }

        /** Harm prevented: an open JDK goes into the image of one processor. */
        @Test
        void anOpenJdkOfOneProcessorIsNoArchiveForIt() {
            temurinAnswers(
                    25,
                    "["
                            + row("x64", "25.0.5.1+2-LTS", LINK_X86, SHA256)
                            + ","
                            + row("aarch64", "25.0.5+11-LTS", LINK_ARM, SHA256)
                            + "]");

            ToolArchives both = tools.temurin(25);

            assertThat(both.version()).as("the fixed one stays").isEqualTo("25.0.5.1+2-LTS");
            assertThat(both.arm64().toString()).as("refused, and why").contains("Java4Shell");
        }

        /** Harm prevented: the fixed JDK is refused, or an open one taken, by a folded version. */
        @Test
        void theFourthPartOfTheVersionIsReadWhereTheVendorKeepsIt() {
            String link = "https://github.com/adoptium/temurin25-binaries/jdk.tar.gz";
            temurinAnswers(
                    25,
                    """
                    [{"binary":{"architecture":"x64","package":{"checksum":"%s","link":"%s"}},
                      "version":{"openjdk_version":"25.0.5.1+2-LTS",
                                 "semver":"25.0.5+100000002.0.LTS"}}]
                    """
                            .formatted(SHA256, link));

            assertThat(tools.temurin(25).version())
                    .as("measured: Adoptium's answer for Temurin 25.0.5.1+2")
                    .isEqualTo("25.0.5.1+2-LTS");
        }

        @Test
        void aTemurinWithATwoDigitPartAboveTheFloorIsTaken() {
            temurinAnswers(
                    25, temurin("25.0.10+1-LTS", "https://github.com/adoptium/jdk.tar.gz", SHA256));

            assertThat(tools.temurin(25).version())
                    .as("10 is above 5 as a number")
                    .isEqualTo("25.0.10+1-LTS");
        }

        /** Harm prevented: a JDK whose Base64 decoder lets data run code goes into a task. */
        @Test
        void aTemurinOpenToJava4ShellIsRefused() {
            temurinAnswers(
                    25, temurin("25.0.5+11-LTS", "https://github.com/adoptium/jdk.tar.gz", SHA256));

            assertThatThrownBy(() -> tools.temurin(25))
                    .as("unknown in the draft, never installed")
                    .isInstanceOf(ToolUnavailable.class)
                    .hasMessageContaining("Java4Shell");
        }

        @Test
        void anEmptyListWithStatus200IsNoJdkOfThatMajor() {
            temurinAnswers(99, "[]");

            assertThatThrownBy(() -> tools.temurin(99))
                    .as("the vendor says an unknown major so")
                    .isInstanceOf(ToolUnavailable.class)
                    .hasMessageContaining("99");
        }

        @Test
        void aVendorThatDoesNotAnswerLeavesItUnavailable() {
            assertThatThrownBy(() -> tools.temurin(21))
                    .as("offline reads as unknown, never as a crash")
                    .isInstanceOf(ToolUnavailable.class)
                    .hasMessageStartingWith("api.adoptium.net did not answer: no such answer");
        }

        @Test
        void anAnswerShapedOtherwiseLeavesItUnavailable() {
            temurinAnswers(21, "{\"message\":\"down\"}");

            assertThatThrownBy(() -> tools.temurin(21))
                    .as("a changed answer is not a crash")
                    .isInstanceOf(ToolUnavailable.class);
        }

        @Test
        void somethingOtherThanJsonLeavesItUnavailable() {
            temurinAnswers(21, "<html>a proxy's page</html>");

            assertThatThrownBy(() -> tools.temurin(21))
                    .as("a proxy's page is no answer")
                    .isInstanceOf(ToolUnavailable.class);
        }
    }

    /** Harm prevented: what a vendor answered runs as root in the build of the image. */
    @Nested
    class WhatGoesIntoLines {
        @ParameterizedTest
        @CsvSource({
            "1.0, http://github.com/a.tgz, a plain connection",
            "1.0, https://evil.example/a.tgz, another host",
            "1.0, https://github.com.evil.example/a.tgz, a host that only starts alike",
            "1.0, https://github.com:8443/a.tgz, another port",
            "1.0, 'https://github.com/a.tgz'';curl x;''', a quote that ends the line's string",
            "'1.0;echo marker', https://github.com/a.tgz, a version with a command"
        })
        void anAnswerHoldingAnythingElseIsRefused(String version, String url, String what) {
            temurinAnswers(21, temurin(version, url, SHA256));

            assertThatThrownBy(() -> tools.temurin(21))
                    .as(what)
                    .isInstanceOf(ToolUnavailable.class);
        }

        @ParameterizedTest
        @CsvSource({"abc", "'; echo marker'"})
        void aDigestThatIsNoHexDigestIsRefused(String digest) {
            temurinAnswers(21, temurin("21", "https://github.com/a.tgz", digest));

            assertThatThrownBy(() -> tools.temurin(21))
                    .as("no check would catch a changed archive")
                    .isInstanceOf(ToolUnavailable.class);
        }

        @Test
        void aDigestInCapitalsIsRefused() {
            temurinAnswers(21, temurin("21", "https://github.com/a.tgz", "D".repeat(64)));

            assertThatThrownBy(() -> tools.temurin(21))
                    .as("sha256sum would refuse nothing it can compare")
                    .isInstanceOf(ToolUnavailable.class);
        }

        @Test
        void aToolBesideAnotherLeavesABrokenLinkStanding() {
            String line = ToolLines.linkBeside("graalvm-25");

            assertThat(line)
                    .as("ln stops the build on a name a broken link holds")
                    .contains(
                            "[ -e /usr/local/bin/\"${f##*/}\" ] || [ -L /usr/local/bin/\"${f##*/}\" ] ||");
        }

        @Test
        void theLinesFetchCheckUnpackAndLink() {
            String line =
                    ToolLines.install(
                            "java",
                            new ToolDownload(
                                    "21", "https://github.com/a.tgz", SHA256, JdkDownloads.HOSTS));

            assertThat(line)
                    .as("one RUN, checked before it is unpacked, stopping on any failure")
                    .startsWith("RUN set -eu; mkdir -p /opt/java;")
                    .contains("curl -fsSL -o /tmp/java.tgz 'https://github.com/a.tgz'")
                    .contains("echo '" + SHA256 + "  /tmp/java.tgz' | sha256sum -c -;")
                    .contains("tar xzf /tmp/java.tgz -C /opt/java --strip-components=1;")
                    .endsWith("ln -sf /opt/java/bin/* /usr/local/bin/");
        }

        @Test
        void aLongerDigestIsCheckedByItsOwnCommand() {
            String line =
                    ToolLines.install(
                            "maven",
                            new ToolDownload(
                                    "3.9.16",
                                    DIST + "a.tar.gz",
                                    SHA512,
                                    Set.of("repo.maven.apache.org")));

            assertThat(line).as("Maven names a sha512").contains("| sha512sum -c -;");
        }

        @Test
        void aToolBesideAnotherLinksOnlyWhatItAdds() {
            String line = ToolLines.linkBeside("graalvm-25");

            assertThat(line)
                    .as("its java must not hide the project's")
                    .contains("[ -e /usr/local/bin/")
                    .doesNotContain("ln -sf");
        }
    }

    /** Harm prevented: a pre-release, or a build of the wrong JDK, is installed as the newest. */
    @Nested
    class Graalvm {
        @Test
        void anOlderReleasesDigestStandsInItsOwnFile() {
            String archive = "graalvm-community-jdk-21.0.2_linux-x64_bin.tar.gz";
            String base =
                    "https://github.com/graalvm/graalvm-ce-builds/releases/download/jdk-21.0.2/";
            answers.put(
                    "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=1",
                    """
                    [{"prerelease":false,"draft":false,"assets":[
                      {"name":"%1$s","browser_download_url":"%2$s%1$s","digest":null},
                      {"name":"%1$s.sha256","browser_download_url":"%2$s%1$s.sha256","digest":null}
                    ]}]
                    """
                            .formatted(archive, base));
            answers.put(base + archive + ".sha256", SHA256 + "\n");

            assertThat(x64(tools.graalvm(21)).digest())
                    .as("every JDK 21 and 17 release is such a one")
                    .isEqualTo(SHA256);
        }

        /** Harm prevented: one odd address in GitHub's answer ends the lookup in a crash. */
        @Test
        void aDigestFileAtNoAddressMakesGraalvmUnknown() {
            String archive = "graalvm-community-jdk-21.0.2_linux-x64_bin.tar.gz";
            answers.put(
                    "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=1",
                    """
                    [{"prerelease":false,"draft":false,"assets":[
                      {"name":"%1$s","browser_download_url":"https://github.com/%1$s","digest":null},
                      {"name":"%1$s.sha256","browser_download_url":"https://github.com/a b","digest":null}
                    ]}]
                    """
                            .formatted(archive));

            assertThatThrownBy(() -> tools.graalvm(21))
                    .as("said as a vendor's failure")
                    .isInstanceOf(ToolUnavailable.class);
        }

        @Test
        void aDigestOfAnotherKindIsRefused() {
            answers.put(
                    "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=1",
                    """
                    [{"prerelease":false,"draft":false,"assets":[
                      {"name":"graalvm-community-jdk-25i6-25.0.5.1_linux-x64_bin.tar.gz",
                       "browser_download_url":"https://github.com/a.tgz","digest":"md5:%s"}]}]
                    """
                            .formatted(SHA256));

            assertThatThrownBy(() -> tools.graalvm(25))
                    .as("the digest says what it is")
                    .isInstanceOf(ToolUnavailable.class);
        }

        @Test
        void anAbsurdMajorInANameIsPassedOver() {
            answers.put(
                    "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=1",
                    """
                    [{"prerelease":false,"draft":false,"assets":[
                      {"name":"graalvm-community-jdk-99999999999999_linux-x64_bin.tar.gz",
                       "browser_download_url":"https://github.com/a.tgz","digest":null}]}]
                    """);

            assertThatThrownBy(() -> tools.graalvm(25))
                    .as("said as none found, never a crash")
                    .isInstanceOf(ToolUnavailable.class);
        }

        private static final String RELEASES =
                "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=1";

        private String release(boolean prerelease, String asset) {
            return """
                    {"prerelease":%s,"draft":false,"assets":[
                      {"name":"%s.sha256","browser_download_url":"https://github.com/x","digest":null},
                      {"name":"%s","browser_download_url":"https://github.com/%s",
                       "digest":"sha256:%s"}]}
                    """
                    .formatted(prerelease, asset, asset, asset, SHA256);
        }

        @Test
        void theNewerNameIsReadForItsMajorAndVersion() {
            answers.put(
                    RELEASES,
                    "["
                            + release(
                                    false,
                                    "graalvm-community-jdk-25i6-25.0.5.1_linux-x64_bin.tar.gz")
                            + "]");

            assertThat(x64(tools.graalvm(25)))
                    .as("a filter on jdk-25 would stop at 25.0.2")
                    .satisfies(
                            g -> {
                                assertThat(g.version()).as("version").isEqualTo("25.0.5.1");
                                assertThat(g.digest()).as("no algorithm's name").isEqualTo(SHA256);
                            });
        }

        /**
         * Harm prevented: an arm64 image without a GraalVM, or with another version than x86-64.
         */
        @Test
        void bothArchivesComeFromTheOneReleaseX64Chose() {
            String arm64 = "graalvm-community-jdk-25i6-25.0.5.1_linux-aarch64_bin.tar.gz";
            String newer = "graalvm-community-jdk-25i7-25.0.6_linux-aarch64_bin.tar.gz";
            answers.put(
                    RELEASES,
                    "["
                            + release(false, newer)
                            + """
                            ,{"prerelease":false,"draft":false,"assets":[
                               {"name":"%1$s","browser_download_url":"https://github.com/%1$s",
                                "digest":"sha256:%2$s"},
                               {"name":"%3$s","browser_download_url":"https://github.com/%3$s",
                                "digest":"sha256:%4$s"}]}]
                            """
                                    .formatted(
                                            arm64,
                                            "b".repeat(64),
                                            arm64.replace("aarch64", "x64"),
                                            SHA256));

            ToolArchives both = tools.graalvm(25);

            assertThat(x64(both).version()).as("chosen by x86-64").isEqualTo("25.0.5.1");
            assertThat(arm64(both))
                    .as("the same version, its own archive and digest")
                    .isEqualTo(
                            new ToolDownload(
                                    "25.0.5.1",
                                    "https://github.com/" + arm64,
                                    "b".repeat(64),
                                    JdkDownloads.HOSTS));
        }

        @Test
        void aReleaseWithoutAnArm64ArchiveHasTheReason() {
            answers.put(
                    RELEASES,
                    "["
                            + release(false, "graalvm-community-jdk-21.0.2_linux-x64_bin.tar.gz")
                            + "]");

            assertThat(tools.graalvm(21).arm64())
                    .as("x86-64 still installs")
                    .isEqualTo(
                            new ToolArchives.Missing(
                                    "GraalVM CE 21.0.2 has no archive with a digest for arm64"));
        }

        @Test
        void theOlderNameIsReadToo() {
            answers.put(
                    RELEASES,
                    "["
                            + release(false, "graalvm-community-jdk-21.0.2_linux-x64_bin.tar.gz")
                            + "]");

            assertThat(tools.graalvm(21).version()).as("before the split").isEqualTo("21.0.2");
        }

        @Test
        void aPrereleaseAndAnotherMajorAreLeftOut() {
            answers.put(
                    RELEASES,
                    "["
                            + release(
                                    true, "graalvm-community-jdk-25i7-25.0.6_linux-x64_bin.tar.gz")
                            + ","
                            + release(
                                    false, "graalvm-community-jdk-26i1-26.0.1_linux-x64_bin.tar.gz")
                            + ","
                            + release(
                                    false,
                                    "graalvm-community-jdk-25i6-25.0.5.1_linux-x64_bin.tar.gz")
                            + "]");

            assertThat(tools.graalvm(25).version())
                    .as("the newest stable of this major")
                    .isEqualTo("25.0.5.1");
        }

        private String fullPageOf26() {
            String one = release(false, "graalvm-community-jdk-26i1-26.0.1_linux-x64_bin.tar.gz");
            return "[" + String.join(",", java.util.Collections.nCopies(5, one)) + "]";
        }

        /** Harm prevented: an older major is unknown once newer releases fill one page. */
        @Test
        void aMajorOnALaterPageIsFound() {
            answers.put(RELEASES, fullPageOf26());
            answers.put(
                    "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=2",
                    "["
                            + release(
                                    false,
                                    "graalvm-community-jdk-25i6-25.0.5.1_linux-x64_bin.tar.gz")
                            + "]");

            assertThat(tools.graalvm(25).version())
                    .as("found on the second page")
                    .isEqualTo("25.0.5.1");
        }

        /** Harm prevented: a list that ends on a full page is asked for pages without end. */
        @Test
        void aFullPageFollowedByAnEmptyOneEndsTheSearch() {
            answers.put(RELEASES, fullPageOf26());
            answers.put(
                    "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=2",
                    "[]");

            assertThatThrownBy(() -> tools.graalvm(25))
                    .as("said as none found once GitHub lists no more")
                    .isInstanceOf(ToolUnavailable.class)
                    .hasMessage("GraalVM names no release for JDK 25");
        }

        /** Harm prevented: a GraalVM whose Base64 decoder lets data run code goes into a task. */
        @ParameterizedTest
        @ValueSource(
                strings = {
                    "graalvm-community-jdk-25i5-25.0.5.0.3_linux-x64_bin.tar.gz",
                    "graalvm-community-jdk-25i1-25.0.1_linux-x64_bin.tar.gz",
                    "graalvm-community-jdk-25.0.2_linux-x64_bin.tar.gz",
                    "graalvm-community-jdk-25i5-25.0.5.1_linux-x64_bin.tar.gz",
                    "graalvm-community-jdk-25i6-25.0.5_linux-x64_bin.tar.gz"
                })
        void theNewestReleaseOpenToJava4ShellIsRefused(String asset) {
            answers.put(RELEASES, "[" + release(false, asset) + "]");

            assertThatThrownBy(() -> tools.graalvm(25))
                    .as("unknown in the draft, never installed")
                    .isInstanceOf(ToolUnavailable.class)
                    .hasMessageContaining("Java4Shell");
        }

        /** Harm prevented: a fixed GraalVM is refused, so the task has none. */
        @ParameterizedTest
        @CsvSource({
            "graalvm-community-jdk-25i10-25.0.10_linux-x64_bin.tar.gz, 25, 25.0.10",
            "graalvm-community-jdk-26i1-26.0.1_linux-x64_bin.tar.gz, 26, 26.0.1"
        })
        void aReleaseAboveTheFloorIsTaken(String asset, int major, String version) {
            answers.put(RELEASES, "[" + release(false, asset) + "]");

            assertThat(tools.graalvm(major).version())
                    .as("parts compared as numbers, and only Java 25 floored")
                    .isEqualTo(version);
        }

        @Test
        void aRateLimitsRefusalLeavesItUnavailable() {
            answers.put(RELEASES, "{\"message\":\"API rate limit exceeded\"}");

            assertThatThrownBy(() -> tools.graalvm(25))
                    .as("60 requests an hour from a shared address")
                    .isInstanceOf(ToolUnavailable.class);
        }
    }

    /** Harm prevented: a vendor's whole answer goes unread, or half of a doubled one is taken. */
    @Nested
    class VendorAnswers {
        private static final String RELEASES =
                "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=1";

        @Test
        void anAnswerLongerThanSnakeYamlsDefaultIsReadWhole() {
            String asset = "graalvm-community-jdk-25i6-25.0.5.1_linux-x64_bin.tar.gz";
            String filler =
                    "{\"prerelease\":true,\"draft\":false,\"assets\":[],\"body\":\""
                            + "x".repeat(1024 * 1024)
                            + "\"},";
            answers.put(
                    RELEASES,
                    "["
                            + filler.repeat(4)
                            + """
                            {"prerelease":false,"draft":false,"assets":[
                              {"name":"%s","browser_download_url":"https://github.com/a",
                               "digest":"sha256:%s"}]}]
                            """
                                    .formatted(asset, SHA256));

            assertThat(tools.graalvm(25).version())
                    .as("GitHub's list of GraalVM's releases was 5.4 MB, SnakeYAML's default 3")
                    .isEqualTo("25.0.5.1");
        }

        @Test
        void aKeyNamedTwiceIsRefused() {
            String link = "https://github.com/adoptium/temurin21-binaries/jdk.tar.gz";
            temurinAnswers(
                    21,
                    """
                    [{"binary":{"architecture":"x64","package":{"checksum":"%1$s","link":"%2$s","link":"%2$s.x"}},
                      "version":{"openjdk_version":"21.0.13+9-LTS","semver":"21.0.13+9.0.LTS"}}]
                    """
                            .formatted(SHA256, link));

            assertThatThrownBy(() -> tools.temurin(21))
                    .as("which of the two a reader takes is no answer")
                    .isInstanceOf(ToolUnavailable.class);
        }

        @ParameterizedTest
        @CsvSource(
                delimiter = '|',
                value = {
                    "[{\"binary\": !!java.io.File \"/etc\"}]   | a tag naming a Java class",
                    "[1] x                                     | trailing text",
                    "[99999999999999999999:00]                 | a base-60 number too large",
                    "[!!int \"x\"]                              | a number tag on no number",
                    "[!!binary \"%%%\"]                         | a binary tag on no base64",
                    "{ &a { [*a]: 1 }: 2 }                     | a key that holds itself",
                })
        void whatIsNoPlainJsonLeavesItUnavailable(String answer, String what) {
            temurinAnswers(21, answer);

            assertThatThrownBy(() -> tools.temurin(21))
                    .as(what)
                    .isInstanceOf(ToolUnavailable.class)
                    .hasMessage("api.adoptium.net answered no JSON");
        }
    }

    /** Harm prevented: a mirror's host lets an archive from any other host into the image. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://other.example.org/maven/apache-maven-3.9.16-bin.tar.gz",
                "http://repo.example.org/maven/apache-maven-3.9.16-bin.tar.gz",
                "https://repo.example.org.other.example/apache-maven-3.9.16-bin.tar.gz"
            })
    void onlyTheMirrorsOwnHostByHttpsIsTaken(String url) {
        assertThatThrownBy(
                        () -> new ToolDownload("3.9.16", url, SHA512, Set.of("repo.example.org")))
                .as("only the mirror's exact host, by https, may stand in for a vendor's")
                .isInstanceOf(ToolUnavailable.class);
    }
}
