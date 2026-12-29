package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.junit.jupiter.api.Test;

/** Harm prevented: a task without a JDK or a Gradle, or with one nobody checked. */
class ToolResolverTest extends DetectionCase {
    private static final String DIGEST = "ab".repeat(32);
    private static final String CURRENT =
            "{\"version\":\"9.9.4\",\"downloadUrl\":\"https://services.gradle.org/distributions/gradle-9.9.4-bin.zip\",\"checksum\":\"%s\"}"
                    .formatted(DIGEST);

    @Test
    void aBuildAloneFindsItsJdkFirstAndEachToolchainWhereGradleLooks() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "jvmToolchain(21)\njvmToolchain(17)");

        List<Finding> answer = resolve(vendors(), false);

        assertThat(value(answer, "env.JAVA_HOME")).isEqualTo("/opt/java-21");
        assertThat(value(answer, "run.1-java-17")).contains("OpenJDK17.tar.gz", DIGEST);
        assertThat(value(answer, "run.2-gradle-jvm-17"))
                .endsWith("ln -sfn /opt/java-17 /usr/lib/jvm/java-17");
        assertThat(Fixture.values(answer, "package."))
                .as("no distribution's JDK beside them")
                .containsExactly("unzip");
    }

    @Test
    void besideAMavenBuildItLeavesJavaHomeToThatOne() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "jvmToolchain(21)");

        List<Finding> answer = resolve(vendors(), true);

        assertThat(answer)
                .extracting(Finding::key)
                .doesNotContain("env.JAVA_HOME", "run.1-java-home");
        assertThat(value(answer, "env.GRADLE_OPTS"))
                .isEqualTo("-Dorg.gradle.java.home=/opt/java-21");
        assertThat(value(answer, "run.1-java-rest"))
                .as("only where none is")
                .contains("command -v");
    }

    @Test
    void theWrappersGradleIsLaidWhereItLooksSoNoHostIsOpenedForIt() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "repositories { mavenCentral() }");
        assertThat(f.values("host.")).as("until it is laid in").contains("services.gradle.org");

        List<Finding> answer = resolve(vendors(), false);

        assertThat(value(answer, "run.3-gradle"))
                .contains(
                        "id -u agent",
                        // As a wrapper itself was seen to name it.
                        "d=~agent/.gradle/wrapper/dists/gradle-9.5.1-bin/iq79hdu3mqx29lgffhp8bfmx;",
                        "'https://services.gradle.org/distributions/gradle-9.5.1-bin.zip'",
                        DIGEST,
                        "touch \"$d/gradle-9.5.1-bin.zip.ok\"",
                        "chown -R agent:");
        assertThat(Fixture.values(answer, "host.")).containsExactly("repo.maven.apache.org");
    }

    @Test
    void anotherServersGradleIsTakenOnlyWithTheDigestTheCheckoutPins() throws IOException {
        String url = "distributionUrl=https\\://corp.example/gradle-9.5.1-bin.zip\n";
        f.write("build.gradle", "").write("gradlew", "").write(Wrapper.FILE, url);

        List<Finding> without = resolve(vendors(), false);
        assertThat(without).extracting(Finding::key).doesNotContain("run.3-gradle");
        assertThat(Fixture.values(without, "host."))
                .as("the wrapper fetches it")
                .contains("corp.example");

        f.write(Wrapper.FILE, url + "distributionSha256Sum=" + DIGEST);
        assertThat(value(resolve(vendors(), false), "run.3-gradle"))
                .contains("corp.example", DIGEST);
    }

    @Test
    void aWrapperThatUnpacksIntoTheProjectKeepsItsHosts() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "");
        f.write(
                Wrapper.FILE,
                "distributionBase=PROJECT\ndistributionUrl=https\\://services.gradle.org/distributions/gradle-9.5.1-bin.zip");

        List<Finding> answer = resolve(vendors(), false);

        assertThat(answer).extracting(Finding::key).doesNotContain("run.3-gradle");
        assertThat(Fixture.values(answer, "host.")).contains("services.gradle.org", "github.com");
    }

    @Test
    void aWrapperThatKeepsItsArchiveElsewhereKeepsItsHosts() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "");
        String standard = java.nio.file.Files.readString(f.checkout.resolve(Wrapper.FILE));

        for (String other : List.of("zipStorePath=other/dists", "zipStoreBase=PROJECT")) {
            f.write(Wrapper.FILE, standard + other + "\n");
            assertThat(Fixture.values(resolve(vendors(), false), "host."))
                    .as(other)
                    .contains("services.gradle.org");
        }
    }

    @Test
    void withoutAWrapperTheNewestStableGradleIsInstalled() throws IOException {
        f.write("build.gradle", "");

        List<Finding> answer = resolve(vendors(), false);

        assertThat(value(answer, "gradle.version")).isEqualTo("9.9.4");
        assertThat(value(answer, "run.3-gradle"))
                .contains(DIGEST, "gradle-9.9.4-bin.zip")
                .endsWith("ln -sf /opt/gradle/bin/* /usr/local/bin/");
    }

    @Test
    void aSilentVendorLeavesTheDistributionsJdkAndTheWrappersHosts() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "jvmToolchain(21)");

        List<Finding> answer =
                resolve(
                        (route, uri) -> {
                            throw new IOException("no");
                        },
                        false);

        assertThat(value(answer, "package.openjdk-21-jdk-headless")).isNotEmpty();
        assertThat(Fixture.values(answer, "host.")).contains("services.gradle.org");
        assertThat(answer)
                .filteredOn(x -> x.key().equals("gradle.java.version"))
                .singleElement()
                .satisfies(x -> assertThat(x.note()).contains("api.adoptium.net did not answer"));
    }

    /** Harm prevented: a person on arm64 confirms a file whose image never builds there. */
    @Test
    void aJdkWithoutAnArm64ArchiveIsSaidAtTheJavaVersion() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "jvmToolchain(21)");

        List<Finding> answer = resolve(vendors(), false);

        assertThat(value(answer, "run.1-java-21"))
                .contains("aarch64) echo 'Temurin names no JDK 21 for arm64' >&2; exit 1 ;;");
        assertThat(answer)
                .filteredOn(x -> x.key().equals("gradle.java.version"))
                .singleElement()
                .satisfies(x -> assertThat(x.note()).contains("on arm64 the image build ends"));
    }

    @Test
    void aJdkOpenToJava4ShellIsNoneAndItsPackageNeither() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "jvmToolchain(25)");

        List<Finding> answer = resolve(vendors(), false);

        assertThat(answer).extracting(Finding::key).noneMatch(key -> key.startsWith("run.1-"));
        assertThat(answer)
                .filteredOn(x -> x.key().equals("package.openjdk-25-jdk-headless"))
                .singleElement()
                .satisfies(x -> assertThat(x.unknown()).isTrue());
    }

    private List<Finding> resolve(VendorFetch fetch, boolean besideMaven) {
        return new ToolResolver(fetch, Wrapper.of(f.checkout), besideMaven)
                .resolve(f.detect().findings(), List.of())
                .findings();
    }

    // As each vendor answers, cut to what is read of it.
    private static VendorFetch vendors() {
        return (route, uri) -> {
            if (uri.getPath().equals("/versions/current")) {
                return CURRENT;
            }
            if (uri.getPath().endsWith(".zip.sha256")) {
                return DIGEST + "\n";
            }
            String major = uri.getPath().replaceAll(".*/latest/(\\d+)/.*", "$1");
            return """
                   [{"binary":{"architecture":"x64","package":{
                       "link":"https://github.com/adoptium/x/OpenJDK%1$s.tar.gz","checksum":"%2$s"}},
                     "version":{"openjdk_version":"%1$s.0.3+9"}}]
                   """
                    .formatted(major, DIGEST);
        };
    }

    private static String value(List<Finding> all, String key) {
        Optional<Finding> found = all.stream().filter(f -> f.key().equals(key)).findFirst();
        return found.map(Finding::value).orElseThrow(() -> new AssertionError(key + " in " + all));
    }
}
