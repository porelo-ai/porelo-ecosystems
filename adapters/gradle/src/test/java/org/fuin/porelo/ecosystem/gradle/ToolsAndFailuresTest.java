package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a person starts with a tool missing or another than asked, and is not told. */
class ToolsAndFailuresTest {
    private static final String DIGEST = "a".repeat(64);
    private static final VendorFetch OFFLINE =
            (route, uri) -> {
                throw new IOException("offline");
            };
    private static final VendorFetch VENDORS =
            (route, uri) -> {
                if (uri.getPath().equals("/versions/current")) {
                    return "{\"version\":\"9.9.4\",\"downloadUrl\":\"https://services.gradle.org/distributions/gradle-9.9.4-bin.zip\",\"checksum\":\"%s\"}"
                            .formatted(DIGEST);
                }
                if (uri.getPath().endsWith(".zip.sha256")) {
                    return DIGEST;
                }
                String major = uri.getPath().replaceAll(".*/latest/(\\d+)/.*", "$1");
                return """
                       [{"binary":{"architecture":"x64","package":{
                           "link":"https://github.com/x/%1$s.tar.gz","checksum":"%2$s"}},
                         "version":{"openjdk_version":"%1$s.0.3+9"}},
                        {"binary":{"architecture":"aarch64","package":{
                           "link":"https://github.com/x/%1$s-arm.tar.gz","checksum":"%2$s"}},
                         "version":{"openjdk_version":"%1$s.0.3+9"}}]
                       """
                        .formatted(major, DIGEST);
            };

    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void fixture() throws IOException {
        f = new Fixture(root);
    }

    private List<Tool> resolved(VendorFetch vendors) {
        Detection before = f.detect();
        return new ToolResolver(vendors, Wrapper.of(f.checkout), false)
                .resolve(before.findings(), before.tools())
                .tools();
    }

    @Test
    void theWrappersGradleAndEachPackagedJdkAreKnownBeforeAnyLookup() throws IOException {
        f.wrapper("9.5.1")
                .write("build.gradle", "jvmToolchain(21)")
                .write("a/build.gradle", "jvmToolchain(17)\n\njvmToolchain(17)");

        assertThat(f.detect().kind()).isEqualTo(new ProjectKind("java", "Java"));
        assertThat(f.detect().tools())
                .extracting(Tool::key, Tool::version, Tool::failure, Tool::findings)
                .containsExactly(
                        tuple("gradle", "9.5.1", "", List.of()),
                        tuple("java", "21", "", List.of("package.openjdk-21-jdk-headless")),
                        tuple("java", "17", "", List.of("package.openjdk-17-jdk-headless")));
        assertThat(f.detect().tools().getLast().asks())
                .as("each place that asks")
                .extracting(ToolAsk::value, ToolAsk::file, ToolAsk::line)
                .containsExactly(
                        tuple("17", "a/build.gradle", 1), tuple("17", "a/build.gradle", 3));
    }

    @Test
    void whatIsAskedOutlivesTheLookupAndEachToolNamesItsOwnLines() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "jvmToolchain(21)\njvmToolchain(17)");

        List<Tool> after = resolved(VENDORS);

        assertThat(after)
                .extracting(Tool::key, Tool::version, Tool::failure)
                .containsExactly(
                        tuple("gradle", "9.5.1", ""),
                        tuple("java", "21", ""),
                        tuple("java", "17", ""));
        assertThat(after.get(0).findings()).contains("run.3-gradle");
        assertThat(after.get(1).findings()).contains("run.1-java-21", "env.JAVA_HOME");
        assertThat(after.get(2).findings())
                .contains("run.1-java-17")
                .doesNotContain("run.1-java-21");
        assertThat(after).allSatisfy(one -> assertThat(one.asks()).as(one.key()).hasSize(1));
    }

    @Test
    void aGradleNobodyPinsIsLookedUpAndAFailureWithoutAVendor() throws IOException {
        f.write("build.gradle", "");
        assertThat(f.detect().tools().getFirst().failure()).isEqualTo(Tools.NOT_LOOKED_UP);

        assertThat(resolved(VENDORS).getFirst())
                .extracting(Tool::version, Tool::failure)
                .containsExactly("9.9.4", "");
        assertThat(resolved(OFFLINE).getFirst())
                .satisfies(one -> assertThat(one.version()).isEmpty())
                .satisfies(one -> assertThat(one.failure()).contains("Gradle", "offline"));
    }

    @Test
    void withoutAVendorAPackagedJdkStandsAndAnotherIsAFailure() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "jvmToolchain(21)\njvmToolchain(20)");

        List<Tool> after = resolved(OFFLINE);

        assertThat(after.get(0))
                .as("the wrapper fetches it in the task")
                .extracting(Tool::version, Tool::failure)
                .containsExactly("9.5.1", "");
        assertThat(after.get(1))
                .as("Ubuntu's of the release asked")
                .extracting(Tool::version, Tool::failure)
                .containsExactly("21", "");
        assertThat(after.get(2))
                .satisfies(one -> assertThat(one.version()).isEmpty())
                .satisfies(one -> assertThat(one.failure()).contains("Java 20", "offline"))
                .satisfies(
                        one ->
                                assertThat(one.asks())
                                        .extracting(ToolAsk::value)
                                        .containsExactly("20"));
    }

    @Test
    void anUnreadFileIsAFailureAndAScanNotSentARemark() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "");
        Files.write(f.checkout.resolve("settings.gradle"), new byte[10_000_000]);
        assertThat(f.detect().unplaced())
                .isNotEmpty()
                .allSatisfy(one -> assertThat(one.failure()).as(one.note()).isTrue());

        f.write("settings.gradle", "plugins { id 'com.gradle.develocity' version '4.0' }");
        assertThat(f.detect().unplaced())
                .singleElement()
                .extracting(Unplaced::failure)
                .isEqualTo(false);
    }
}
