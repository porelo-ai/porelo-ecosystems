package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.npm.Fixture.finding;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** Harm prevented: the image holds another tool than the project asks, or an unchecked one. */
class WhatTheImageInstallsTest {
    private static final String INDEX =
            """
            [{"version":"v28.0.0-alpha.1","files":["linux-x64"],"lts":false},
             {"version":"v27.1.0","files":["linux-x64"],"lts":false},
             {"version":"v26.16.0","files":["osx-x64-pkg"],"lts":"Lithium"},
             {"version":"v26.15.1","files":["linux-x64"],"lts":"Lithium"},
             {"version":"v24.24.0","files":["linux-x64"],"lts":"Krypton"},
             {"version":"v24.9.0","files":["linux-x64"],"lts":false},
             {"version":"v18.20.8","files":["linux-x64"],"lts":"Hydrogen"},
             {"version":"v12.22.12","files":["linux-x64"],"lts":"Erbium"}]""";

    private final Map<String, String> answers = new HashMap<>(Map.of("/dist/index.json", INDEX));
    private final List<String> asked = new ArrayList<>();

    private final VendorFetch vendor =
            (route, uri) -> {
                String path = uri.getRawPath();
                asked.add(path);
                if (path.endsWith("/SHASUMS256.txt")) {
                    String version = path.split("/")[2];
                    return "b".repeat(64)
                            + "  node-"
                            + version
                            + "-linux-x64.tar.gz\n"
                            + "a".repeat(64)
                            + "  node-"
                            + version
                            + "-linux-x64.tar.xz\n"
                            + (version.equals("v12.22.12")
                                    ? ""
                                    : "c".repeat(64)
                                            + "  node-"
                                            + version
                                            + "-linux-arm64.tar.xz\n");
                }
                String answer = answers.get(path);
                if (answer == null) {
                    throw new IOException("404");
                }
                return answer;
            };

    private WhatTheImageInstallsTest published(String path, String version, String engines) {
        answers.put(
                "/" + path + "/" + version,
                "{\"engines\":{\"node\":\"%s\"},\"dist\":{\"tarball\":\"https://registry.npmjs.org/p-%s.tgz\",\"integrity\":\"sha512-%s\"}}"
                        .formatted(
                                engines,
                                version,
                                Base64.getEncoder().encodeToString(new byte[64])));
        return this;
    }

    private void tags(String path, String tags) {
        answers.put("/-/package/" + path + "/dist-tags", tags);
    }

    private List<Finding> resolve(Finding... findings) {
        return new ToolResolver(vendor).resolve(List.of(findings), List.of()).findings();
    }

    private static Finding found(List<Finding> all, String key) {
        return all.stream()
                .filter(f -> f.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no " + key + " among " + all));
    }

    @ParameterizedTest
    @CsvSource({
        "24, 24.24.0",
        "v24.9.0, 24.9.0",
        "lts/krypton, 24.24.0",
        "lts/*, 26.15.1",
        "node, 27.1.0",
        "27, 27.1.0",
        ">=12.20.0, 26.15.1",
        "'>= 4, <13', 12.22.12",
        "^24.10 || ^27, 24.24.0",
        "26.x, 26.15.1",
        "12 - 24, 24.24.0",
        "~24.9, 24.9.0",
    })
    void aWishIsMetByTheNewestReleaseItTakes(String wish, String version) {
        assertThat(new NodeDownloads(vendor).node(wish).version()).isEqualTo(version);
    }

    @Test
    void nodeIsFetchedCheckedAndUnpackedAndSaysWhatWasTaken() {
        List<Finding> all = resolve(finding(NodeNeed.KEY, ">=18"), finding("package.g++", "g++"));

        assertThat(found(all, "run.1-node").value())
                .contains(
                        "'https://nodejs.org/dist/v26.15.1/node-v26.15.1-linux-x64.tar.xz'",
                        "a".repeat(64),
                        "check=sha256sum");
        assertThat(found(all, "run.1-node").note()).contains("26.15.1", ">=18");
        assertThat(found(all, "package.xz-utils").value()).isEqualTo("xz-utils");
        assertThat(found(all, "env.npm_config_nodedir").value()).isEqualTo("/opt/node");
    }

    /** Harm prevented: one committed file serves half of a team, or checks the wrong digest. */
    @Test
    void nodesLineHoldsBothProcessorsArchivesOfOneVersion() {
        List<Finding> all = resolve(finding(NodeNeed.KEY, "24"));

        String file = "url='https://nodejs.org/dist/v24.24.0/node-v24.24.0-linux-";
        assertThat(found(all, "run.1-node").value())
                .as("each with its own digest, from the sums read once")
                .contains(
                        "x86_64) " + file + "x64.tar.xz'; sum='" + "a".repeat(64) + "'",
                        "aarch64) " + file + "arm64.tar.xz'; sum='" + "c".repeat(64) + "'");
        assertThat(asked).as("no further request").hasSize(2);
    }

    /** Harm prevented: a person on arm64 confirms a file whose image never builds there. */
    @Test
    void anOldNodeWithoutAnArm64ArchiveStillServesX64AndSaysSo() {
        List<Finding> all = resolve(finding(NodeNeed.KEY, "12"));

        assertThat(found(all, "run.1-node").value())
                .as("x86-64 as before, arm64 ends with the reason")
                .contains(
                        "node-v12.22.12-linux-x64.tar.xz'",
                        "aarch64) echo 'Node 12.22.12 has no Linux archive for arm64' >&2; exit 1");
        assertThat(found(all, NodeNeed.KEY).note())
                .as("said at the tool")
                .contains("on arm64 the image build ends: Node 12.22.12 has no Linux archive");
    }

    @Test
    void anExactManagerIsFetchedInThatVersionAlone() {
        published("%40nubjs%2Fnub", "0.11.6", ">=99");

        List<Finding> all =
                resolve(finding(NodeNeed.KEY, "24"), finding(ManagerNeed.KEY, "nub 0.11.6"));

        assertThat(found(all, "run.2-nub").value())
                .contains(
                        "'https://registry.npmjs.org/p-0.11.6.tgz'",
                        "0".repeat(128),
                        "sha512sum -c");
        assertThat(asked).noneMatch(path -> path.contains("dist-tags"));
    }

    /** Harm prevented: a package manager that does not start on the project's Node. */
    @Test
    void aRangeIsMetByTheNewestReleaseThatRunsOnTheNode() {
        tags(
                "pnpm",
                "{\"latest\":\"12.1.0\",\"next-13\":\"13.0.0\",\"latest-11\":\"11.2.0\","
                        + "\"latest-10\":\"10.3.0\",\"rc\":\"12.2.0-rc.1\",\"latest-8\":\"8.1.0\"}");
        published("pnpm", "12.1.0", ">=22").published("pnpm", "11.2.0", ">=22");
        published("pnpm", "10.3.0", ">=18").published("pnpm", "8.1.0", ">=16");
        Finding manager = finding(ManagerNeed.KEY, "pnpm >=9");

        assertThat(found(resolve(finding(NodeNeed.KEY, "24"), manager), "run.2-pnpm").note())
                .contains("pnpm 12.1.0");
        assertThat(found(resolve(finding(NodeNeed.KEY, "18"), manager), "run.2-pnpm").note())
                .contains("pnpm 10.3.0");
        assertThat(found(resolve(finding(NodeNeed.KEY, "12"), manager), ManagerNeed.KEY).unknown())
                .as("none runs there")
                .isTrue();
    }

    @Test
    void aRangeNoTagMeetsIsLookedUpAmongAllReleases() {
        tags("%40yarnpkg%2Fcli-dist", "{\"latest\":\"4.19.0\",\"v3\":\"3.8.7\"}");
        answers.put(
                "/%40yarnpkg%2Fcli-dist",
                "{\"versions\":{\"2.4.1\":{},\"2.4.3\":{},\"2.4.4-rc.1\":{},\"3.8.7\":{}}}");
        published("%40yarnpkg%2Fcli-dist", "2.4.3", "");

        assertThat(
                        found(
                                        resolve(
                                                finding(NodeNeed.KEY, "24"),
                                                finding(ManagerNeed.KEY, "yarn 2")),
                                        "run.2-yarn")
                                .note())
                .contains("yarn 2.4.3");
    }

    /** Harm prevented: a tag of an older major stands in for the newest release that fits. */
    @Test
    void aTagCountsOnlyWhereItIsTheNewestThatFits() {
        tags("pnpm", "{\"latest\":\"12.1.0\",\"latest-10\":\"10.9.0\",\"latest-9\":\"9.15.9\"}");
        answers.put(
                "/pnpm",
                "{\"versions\":{\"9.15.9\":{},\"10.4.0\":{},\"10.4.1\":{},\"10.9.0\":{}}}");
        published("pnpm", "10.4.1", "").published("pnpm", "9.15.9", "");

        assertThat(
                        found(
                                        resolve(
                                                finding(NodeNeed.KEY, "24"),
                                                finding(ManagerNeed.KEY, "pnpm <10.5")),
                                        "run.2-pnpm")
                                .note())
                .contains("pnpm 10.4.1");
    }

    @Test
    void theFirstYarnComesFromItsOwnPackage() {
        tags("yarn", "{\"latest\":\"1.22.22\",\"berry\":\"2.4.3\"}");
        published("yarn", "1.22.22", ">=4");

        assertThat(
                        found(
                                        resolve(
                                                finding(NodeNeed.KEY, "24"),
                                                finding(ManagerNeed.KEY, "yarn 1")),
                                        "run.2-yarn")
                                .note())
                .contains("yarn 1.22.22");
    }

    @Test
    void aVendorThatDoesNotAnswerLeavesTheToolUnknownAndInstallsNothing() {
        List<Finding> noNode =
                new ToolResolver(
                                (route, uri) -> {
                                    throw new IOException("offline");
                                })
                        .resolve(
                                List.of(
                                        finding(NodeNeed.KEY, "24"),
                                        finding(ManagerNeed.KEY, "pnpm 11.3.0")),
                                List.of())
                        .findings();
        List<Finding> noManager =
                resolve(finding(NodeNeed.KEY, "24"), finding(ManagerNeed.KEY, "pnpm 11.3.0"));

        assertThat(noNode).noneMatch(f -> f.key().startsWith("run."));
        assertThat(found(noNode, NodeNeed.KEY).unknown()).isTrue();
        assertThat(found(noNode, NodeNeed.KEY).note())
                .contains("Node 24 was asked", "nodejs.org did not answer");
        assertThat(found(noManager, ManagerNeed.KEY).unknown()).isTrue();
        assertThat(noManager).filteredOn(f -> f.key().startsWith("run.")).hasSize(1);
    }

    // One fault each; without it, every row would install.
    static Stream<Arguments> answersThatAreNoPlainDownload() {
        String digest = Base64.getEncoder().encodeToString(new byte[64]);
        String here = "https://registry.npmjs.org/p.tgz";
        return Stream.of(
                Arguments.of("another host", "https://evil.example/p.tgz", "sha512-" + digest),
                Arguments.of("another kind of digest", here, "sha384-" + digest),
                Arguments.of("a short digest", here, "sha512-AAAA"),
                Arguments.of("no digest", here, "sha512-%" + digest.substring(1)));
    }

    /** Harm prevented: what a vendor answered runs as root in the image's line. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("answersThatAreNoPlainDownload")
    void anAnswerThatIsNoPlainDownloadInstallsNothing(String fault, String archive, String digest) {
        answers.put(
                "/pnpm/11.3.0",
                "{\"dist\":{\"tarball\":\"%s\",\"integrity\":\"%s\"}}".formatted(archive, digest));

        assertThat(resolve(finding(NodeNeed.KEY, "24"), finding(ManagerNeed.KEY, "pnpm 11.3.0")))
                .noneMatch(f -> f.key().startsWith("run.2"));
    }

    /** Harm prevented: a project that also tests the coming Node gets no Node and no manager. */
    @Test
    void aNodeOnlyThePreReleasesHaveLeavesTheNewestReleasedOneOfTheWorkflows(@TempDir Path root)
            throws IOException {
        published("pnpm", "10.3.0", ">=18");
        Fixture f =
                new Fixture(root)
                        .write("package.json", "{\"packageManager\": \"pnpm@10.3.0\"}")
                        .write(
                                ".github/workflows/ci.yml",
                                Fixture.WORKFLOW.replace("16, 22.x, 20", "24, 26, 28"));

        List<Finding> all =
                new ToolResolver(vendor).resolve(f.detect().findings(), List.of()).findings();

        assertThat(found(all, "run.1-node").value()).as("Node").contains("node-v26.15.1-linux-x64");
        assertThat(found(all, "run.2-pnpm").note()).as("its manager").contains("pnpm 10.3.0");
    }
}
