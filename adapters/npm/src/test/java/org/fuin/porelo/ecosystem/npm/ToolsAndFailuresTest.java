package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.Processor;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a person starts with a tool missing or another than asked, and is not told. */
class ToolsAndFailuresTest {
    private static final String NODES =
            """
            [{"version":"v24.24.0","files":["linux-x64"],"lts":"Krypton"},
             {"version":"v22.1.0","files":["linux-x64"],"lts":"Jod"}]""";
    private static final VendorFetch VENDORS =
            (route, uri) -> {
                String path = uri.getRawPath();
                if (path.equals("/dist/index.json")) {
                    return NODES;
                }
                if (path.endsWith("/SHASUMS256.txt")) {
                    String version = path.split("/")[2];
                    return "%s  node-%s-linux-x64.tar.xz\n%s  node-%s-linux-arm64.tar.xz\n"
                            .formatted("a".repeat(64), version, "b".repeat(64), version);
                }
                if (path.equals("/pnpm/10.5.2")) {
                    return "{\"engines\":{\"node\":\">=18\"},\"dist\":{\"tarball\":\"https://registry.npmjs.org/pnpm-10.5.2.tgz\",\"integrity\":\"sha512-%s\"}}"
                            .formatted(Base64.getEncoder().encodeToString(new byte[64]));
                }
                throw new IOException("404");
            };
    private static final VendorFetch OFFLINE =
            (route, uri) -> {
                throw new IOException("offline");
            };

    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void fixture() throws IOException {
        f = new Fixture(root);
    }

    private List<Tool> resolved(VendorFetch vendors) {
        Detection before = f.detect();
        return new ToolResolver(vendors).resolve(before.findings(), before.tools()).tools();
    }

    private static Tool tool(List<Tool> all, String key) {
        return all.stream().filter(one -> one.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void theRangeAskedOutlivesTheVersionChosen() throws IOException {
        f.write(
                "package.json",
                "{\n\"packageManager\": \"pnpm@10.5.2\",\n\"engines\": {\"node\": \">=22\"}}");

        Detection before = f.detect();

        assertThat(before.kind()).isEqualTo(new ProjectKind("node", "Node"));
        assertThat(before.tools())
                .extracting(Tool::key, Tool::version, Tool::failure)
                .containsExactly(
                        tuple("node", "", Tools.NOT_LOOKED_UP),
                        tuple("pnpm", "", Tools.NOT_LOOKED_UP));
        List<Tool> after = resolved(VENDORS);
        assertThat(after)
                .extracting(Tool::key, Tool::version, Tool::failure)
                .containsExactly(tuple("node", "24.24.0", ""), tuple("pnpm", "10.5.2", ""));
        assertThat(tool(after, "node").asks())
                .extracting(ToolAsk::value, ToolAsk::file, ToolAsk::line)
                .containsExactly(tuple(">=22", "package.json", 3));
        assertThat(tool(after, "node").findings())
                .contains("package.libatomic1", "run.1-node")
                .doesNotContain("run.2-pnpm");
        assertThat(tool(after, "pnpm").findings()).containsExactly("run.2-pnpm");
    }

    @Test
    void theHeadersAnAddonIsCompiledWithBelongToNode() throws IOException {
        f.write("package.json", "{}").write("binding.gyp", "{}");

        assertThat(tool(resolved(VENDORS), "node").findings()).contains("env.npm_config_nodedir");
    }

    @Test
    void theNpmInsideNodeNeedsNoVersion() throws IOException {
        f.write("package.json", "{}");

        assertThat(tool(resolved(VENDORS), "npm"))
                .satisfies(one -> assertThat(one.version()).isEmpty())
                .satisfies(one -> assertThat(one.failure()).isEmpty())
                .satisfies(one -> assertThat(one.findings()).contains("run.1-node"));
    }

    @Test
    void eachWorkflowThatTestsANodeAsksForIt() throws IOException {
        f.write("package.json", "{}");
        for (String version : List.of("22", "24")) {
            f.write(
                    ".github/workflows/v" + version + ".yml",
                    """
                    jobs:
                      test:
                        steps:
                          - uses: actions/setup-node@v4
                            with:
                              node-version: %s
                    """
                            .formatted(version));
        }

        assertThat(tool(f.detect().tools(), "node").asks())
                .extracting(ToolAsk::value)
                .containsExactly("24", "22");
    }

    @Test
    void aVendorWithoutAnAnswerIsAFailureOfEachTool() throws IOException {
        f.write("package.json", "{\"packageManager\": \"pnpm@10.5.2\"}");

        List<Tool> after = resolved(OFFLINE);

        assertThat(tool(after, "node").failure()).contains("lts/*", "offline");
        assertThat(tool(after, "pnpm"))
                .satisfies(one -> assertThat(one.failure()).contains("needs Node"))
                .satisfies(one -> assertThat(one.asks()).hasSize(1));
        assertThat(after).allSatisfy(one -> assertThat(one.version()).isEmpty());
    }

    @Test
    void aManagerNoVendorHasIsAFailureBesideItsNode() throws IOException {
        f.write("package.json", "{\"packageManager\": \"pnpm@9.9.9\"}");

        assertThat(resolved(VENDORS))
                .satisfiesExactly(
                        node -> assertThat(node.failure()).isEmpty(),
                        pnpm -> assertThat(pnpm.failure()).contains("pnpm 9.9.9", "404"));
    }

    @Test
    void aManagerNotInstalledKeepsItsNameAndWhatIsAsked() throws IOException {
        f.write("package.json", "{\"packageManager\": \"bun@1.2.3\"}");

        assertThat(tool(f.detect().tools(), "bun"))
                .satisfies(one -> assertThat(one.name()).isEqualTo("Bun"))
                .satisfies(one -> assertThat(one.failure()).contains("does not know"))
                .satisfies(
                        one ->
                                assertThat(one.asks())
                                        .extracting(ToolAsk::value)
                                        .containsExactly("1.2.3"));
    }

    @Test
    void anUnreadableVersionFileLeavesNodeAFailureInsteadOfAnotherOne() throws IOException {
        f.write("package.json", "{\"engines\": {\"node\": \">=22\"}}");
        Files.write(f.checkout.resolve(".nvmrc"), new byte[BoundedFile.BY_HAND + 1]);

        assertThat(tool(resolved(VENDORS), "node"))
                .extracting(Tool::version, Tool::failure)
                .containsExactly("", ".nvmrc is too large or cannot be read");
    }

    @Test
    void anUnreadLockfileIsAFailureAndAScriptAnInstallRunsARemark() throws IOException {
        f.write("package.json", "{}").write("package-lock.json", "{");
        assertThat(f.detect().unplaced()).extracting(Unplaced::failure).containsExactly(true);

        f.write("package-lock.json", Fixture.LOCK);
        assertThat(f.detect().unplaced())
                .isNotEmpty()
                .allSatisfy(one -> assertThat(one.failure()).as(one.note()).isFalse());
    }

    @Test
    void withoutANodeForThisProcessorItsManagerIsMissingToo() throws IOException {
        String own = Processor.here() == Processor.ARM64 ? "arm64" : "x64";
        VendorFetch another =
                (route, uri) ->
                        VENDORS.text(route, uri)
                                .replace("linux-" + own + ".tar.xz", "linux-riscv.tar.xz");
        f.write("package.json", "{}");
        assertThat(resolved(another)).extracting(Tool::key).containsExactly("node", "npm");
        assertThat(resolved(another))
                .allSatisfy(one -> assertThat(one.failure()).as(one.key()).isNotEmpty());

        f.write("package.json", "{\"packageManager\": \"pnpm@10.5.2\"}");
        assertThat(tool(resolved(another), "pnpm"))
                .satisfies(one -> assertThat(one.version()).isEmpty())
                .satisfies(one -> assertThat(one.failure()).contains("needs Node"));
    }

    @Test
    void aPinThatLeavesTheEnginesUnmetIsAFailureNamingBothPlaces() throws IOException {
        f.write(".nvmrc", "22").write("package.json", "{\"engines\": {\"node\": \">=24\"}}");

        assertThat(tool(resolved(VENDORS), "node"))
                .satisfies(one -> assertThat(one.version()).isEqualTo("22.1.0"))
                .satisfies(
                        one ->
                                assertThat(one.failure())
                                        .isEqualTo(
                                                ">=24 is asked in package.json:1, which 22.1.0"
                                                        + " does not meet"))
                .satisfies(
                        one ->
                                assertThat(one.asks())
                                        .extracting(ToolAsk::value, ToolAsk::file)
                                        .containsExactly(
                                                tuple("22", ".nvmrc"),
                                                tuple(">=24", "package.json")));
    }

    @Test
    void theOtherVersionsAWorkflowTestsAreNoFailure() throws IOException {
        f.write("package.json", "{}")
                .write(
                        ".github/workflows/v.yml",
                        """
                        jobs:
                          test:
                            strategy: {matrix: {node: [22, 24]}}
                            steps:
                              - uses: actions/setup-node@v4
                                with: {node-version: "${{ matrix.node }}"}
                        """);

        assertThat(tool(resolved(VENDORS), "node"))
                .extracting(Tool::version, Tool::failure)
                .containsExactly("24.24.0", "");
    }

    @Test
    void aManagerThatNeedsAnotherNodeIsAFailure() throws IOException {
        VendorFetch newer =
                (route, uri) -> VENDORS.text(route, uri).replace("\">=18\"", "\">=24\"");
        f.write(".nvmrc", "22").write("package.json", "{\"packageManager\": \"pnpm@10.5.2\"}");

        assertThat(tool(resolved(newer), "pnpm"))
                .extracting(Tool::version, Tool::failure)
                .containsExactly("10.5.2", "it needs Node >=24, and 22.1.0 is there");
    }

    @Test
    void aManagerTheEnginesLeaveOutIsAFailure() throws IOException {
        f.write(
                "package.json",
                "{\"packageManager\": \"pnpm@10.5.2\", \"engines\": {\"pnpm\": \">=11\"}}");

        assertThat(tool(resolved(VENDORS), "pnpm"))
                .satisfies(one -> assertThat(one.version()).isEqualTo("10.5.2"))
                .satisfies(one -> assertThat(one.failure()).startsWith(">=11 is asked in"))
                .satisfies(
                        one ->
                                assertThat(one.asks())
                                        .extracting(ToolAsk::value)
                                        .containsExactly("10.5.2", ">=11"));
    }

    @Test
    void anUnreadWorkflowIsAFailureWhereItWouldDecide() throws IOException {
        f.write("package.json", "{}").write(".github/workflows/ci.yml", "jobs: [");
        assertThat(f.detect().unplaced())
                .extracting(Unplaced::file, Unplaced::failure)
                .containsExactly(tuple(".github/workflows/ci.yml", true));

        f.write(".nvmrc", "22");
        assertThat(f.detect().unplaced()).as("a pin goes before it").isEmpty();
    }
}
