package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.Processor;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.junit.jupiter.api.Test;

/** Harm prevented: a person starts with a tool missing or another than asked, and is not told. */
class ToolsAndFailuresTest extends DetectionCase {
    private static final VendorFetch OFFLINE =
            (route, uri) -> {
                throw new IOException("offline");
            };
    private static final VendorFetch VENDORS =
            (route, uri) -> {
                String address = uri.toString();
                if (address.contains("api.adoptium.net")) {
                    String major = uri.getPath().replaceAll(".*/latest/(\\d+)/.*", "$1");
                    return """
                           [{"binary":{"architecture":"x64","package":{
                               "link":"https://github.com/x/%1$s.tar.gz","checksum":"%2$s"}},
                             "version":{"openjdk_version":"%1$s.0.6+8"}},
                            {"binary":{"architecture":"aarch64","package":{
                               "link":"https://github.com/x/%1$s-arm.tar.gz","checksum":"%2$s"}},
                             "version":{"openjdk_version":"%1$s.0.6+8"}}]
                           """
                            .formatted(major, "a".repeat(64));
                }
                if (address.endsWith("maven-metadata.xml")) {
                    return "<metadata><versioning><versions><version>3.9.16</version></versions></versioning></metadata>";
                }
                if (address.endsWith(".sha512")) {
                    return "b".repeat(128);
                }
                throw new IOException("nothing at " + uri);
            };

    private static final String GRAALVM =
            "https://github.com/graalvm/graalvm-ce-builds/releases/download/jdk-25i6-25.0.5.1/graalvm-community-jdk-25i6-25.0.5.1_linux-%s_bin.tar.gz";
    private static final String ARCH = Processor.here() == Processor.ARM64 ? "aarch64" : "x64";

    private List<Tool> resolved(VendorFetch vendors) {
        Detection before = detect();
        return new ToolResolver(vendors).resolve(before.findings(), before.tools()).tools();
    }

    private static Tool tool(List<Tool> all, String key) {
        return all.stream().filter(one -> one.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void eachPlaceThatAsksForAJavaOutlivesTheLookup() throws IOException {
        f.pom(
                        "pom.xml",
                        Fixture.project(
                                "root",
                                "<modules><module>a</module></modules>\n"
                                        + Fixture.properties("maven.compiler.release", "17")))
                .pom(
                        "a/pom.xml",
                        Fixture.project("a", Fixture.properties("maven.compiler.release", "20")));

        assertThat(detect().kind()).isEqualTo(new ProjectKind("java", "Java"));
        assertThat(detect().tools())
                .extracting(Tool::key, Tool::version, Tool::failure)
                .containsExactly(tuple("java", "21", ""), tuple("maven", "", Tools.NOT_LOOKED_UP));
        List<Tool> after = resolved(VENDORS);
        assertThat(after)
                .extracting(Tool::key, Tool::version, Tool::failure)
                .containsExactly(tuple("java", "20", ""), tuple("maven", "3.9.16", ""));
        assertThat(tool(after, "java").asks())
                .extracting(ToolAsk::value, ToolAsk::file)
                .containsExactly(tuple("17", "pom.xml"), tuple("20", "a/pom.xml"));
        assertThat(tool(after, "java").findings())
                .contains("run.1-java-20", "env.JAVA_HOME")
                .doesNotContain("package.openjdk-21-jdk-headless");
        assertThat(tool(after, "maven").findings())
                .containsExactly("run.3-maven", "env.MAVEN_HOME");
    }

    @Test
    void withoutAVendorADistributionsPackageIsAFailureOnlyWhereItIsNotWhatIsAsked()
            throws IOException {
        f.pom("pom.xml", Fixture.project("root", ""));
        assertThat(resolved(OFFLINE))
                .as("there, and nothing asked")
                .extracting(Tool::key, Tool::version, Tool::failure, Tool::findings)
                .containsExactly(
                        tuple("java", "", "", List.of("package.default-jdk-headless")),
                        tuple("maven", "", "", List.of("package.maven")));

        f.pom(
                "pom.xml",
                Fixture.project(
                        "root",
                        Fixture.properties("java.version", "21")
                                + "<prerequisites><maven>3.9.9</maven></prerequisites>"));
        assertThat(resolved(OFFLINE))
                .satisfiesExactly(
                        java ->
                                assertThat(java)
                                        .extracting(Tool::version, Tool::failure)
                                        .containsExactly("21", ""),
                        maven -> assertThat(maven.failure()).contains("3.9.9", "offline"));
    }

    @Test
    void theWrappersMavenIsKnownBeforeAnyLookup() throws IOException {
        f.pom("pom.xml", Fixture.project("root", ""))
                .pom("mvnw", "")
                .pom(
                        WrapperProperties.FILE,
                        "distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.11/apache-maven-3.9.11-bin.zip\n");

        Tool maven = tool(detect().tools(), "maven");

        assertThat(maven).extracting(Tool::version, Tool::failure).containsExactly("3.9.11", "");
        assertThat(tool(resolved(OFFLINE), "maven")).isEqualTo(maven);
    }

    @Test
    void aJavaThatCannotBeToldIsAFailureThoughAJdkStandsIn() throws IOException {
        f.pom("pom.xml", Fixture.project("root", Fixture.properties("java.version", "${nowhere}")));

        assertThat(tool(resolved(VENDORS), "java"))
                .satisfies(one -> assertThat(one.version()).isEqualTo("25"))
                .satisfies(one -> assertThat(one.failure()).contains("${nowhere}"));
    }

    @Test
    void graalvmAndShfmtSayWhyTheyAreNotThere() throws IOException {
        f.pom(
                "pom.xml",
                Fixture.project(
                        "root",
                        """
                        <build><plugins>
                          <plugin><groupId>org.graalvm.buildtools</groupId>
                            <artifactId>native-maven-plugin</artifactId></plugin>
                          <plugin><groupId>com.diffplug.spotless</groupId>
                            <artifactId>spotless-maven-plugin</artifactId>
                            <configuration><shell><shfmt><version>3.8.0</version></shfmt></shell>
                            </configuration></plugin>
                        </plugins></build>
                        """));

        assertThat(detect().tools())
                .extracting(Tool::key)
                .containsExactly("java", "maven", "graalvm", "shfmt");
        List<Tool> after = resolved(OFFLINE);
        assertThat(tool(after, "graalvm").failure()).contains("only beside a JDK fetched too");
        assertThat(tool(after, "shfmt"))
                .satisfies(one -> assertThat(one.failure()).contains("shfmt 3.8.0", "offline"))
                .satisfies(one -> assertThat(one.asks()).hasSize(1));
    }

    @Test
    void aPinnedGraalvmIsBothToolsAndOneWithoutADigestAFailure() throws IOException {
        f.pom(
                "pom.xml",
                Fixture.project(
                        "root",
                        "<properties><x.url>%s</x.url><x.sha256>%s</x.sha256><y.url>%s</y.url><y.sha256>%s</y.sha256></properties>"
                                .formatted(
                                        GRAALVM.formatted("x64"),
                                        "a".repeat(64),
                                        GRAALVM.formatted("aarch64"),
                                        "b".repeat(64))));

        assertThat(detect().tools())
                .extracting(Tool::key)
                .containsExactly("java", "maven", "graalvm");
        assertThat(tool(resolved(OFFLINE), "graalvm").asks())
                .as("the pins, which stand on one line")
                .extracting(ToolAsk::value)
                .containsExactly("25.0.5.1");
        assertThat(resolved(OFFLINE))
                .extracting(Tool::key, Tool::version, Tool::failure)
                .containsExactly(
                        tuple("java", "25", ""),
                        tuple("maven", "", ""),
                        tuple("graalvm", "25", ""));

        f.pom(
                "pom.xml",
                Fixture.project("root", Fixture.properties("x.url", GRAALVM.formatted("x64"))));
        assertThat(detect().unplaced())
                .singleElement()
                .satisfies(one -> assertThat(one.note()).contains("without a digest"))
                .satisfies(one -> assertThat(one.failure()).isTrue());
    }

    @Test
    void anUnreadPomIsOneFailureAndNoFinding() throws IOException {
        f.pom("pom.xml", Fixture.project("root", "<modules><module>gone</module></modules>"));

        assertThat(detect().unplaced())
                .singleElement()
                .satisfies(one -> assertThat(one.note()).contains("module gone", "missing"))
                .satisfies(one -> assertThat(one.failure()).isTrue());
        assertThat(detect().findings()).noneMatch(one -> one.key().startsWith("unknown."));
        assertThat(tool(detect().tools(), "java").failure()).contains("module gone");
    }

    @Test
    void settingsMavenStopsOnAreAFailure() throws IOException {
        f.pom("pom.xml", Fixture.project("root", "")).settings("<settings><mirrors>");

        assertThat(detect().unplaced())
                .singleElement()
                .satisfies(one -> assertThat(one.file()).isEqualTo(".m2/settings.xml"))
                .satisfies(one -> assertThat(one.failure()).isTrue());
    }

    @Test
    void aProgramNoPackageHoldsIsAFailureAndAProfileLeftOffARemark() throws IOException {
        String exec =
                plugin(
                        "org.codehaus.mojo",
                        "exec-maven-plugin",
                        "<configuration><executable>nosuch</executable></configuration>");
        f.pom("pom.xml", Fixture.project("root", exec));
        assertThat(detect().unplaced()).extracting(Unplaced::failure).containsExactly(true);

        f.pom(
                "pom.xml",
                Fixture.project(
                        "root", "<profiles><profile><id>x</id>" + exec + "</profile></profiles>"));
        assertThat(detect().unplaced()).extracting(Unplaced::failure).containsExactly(false);
    }

    private static String enforced(String rule, String range) {
        return plugin(
                "org.apache.maven.plugins",
                "maven-enforcer-plugin",
                "<configuration><rules><%1$s><version>%2$s</version></%1$s></rules></configuration>"
                        .formatted(rule, range));
    }

    @Test
    void aMavenThatAPomLeavesOutIsAFailureWhoeverChoseIt() throws IOException {
        String enforced = enforced("requireMavenVersion", "[3.9,)");
        f.pom("pom.xml", Fixture.project("root", enforced))
                .pom("mvnw", "")
                .pom(
                        WrapperProperties.FILE,
                        "distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.8.8/apache-maven-3.8.8-bin.zip\n");

        assertThat(tool(detect().tools(), "maven"))
                .satisfies(one -> assertThat(one.version()).isEqualTo("3.8.8"))
                .satisfies(
                        one ->
                                assertThat(one.failure())
                                        .startsWith("[3.9,) is asked in pom.xml:")
                                        .endsWith("3.8.8 does not meet"));
        assertThat(tool(resolved(VENDORS), "maven")).isEqualTo(tool(detect().tools(), "maven"));
    }

    @Test
    void aModuleThatAsksForAnotherMavenIsAFailureAfterTheLookup() throws IOException {
        f.pom(
                        "pom.xml",
                        Fixture.project(
                                "root",
                                "<modules><module>a</module></modules>"
                                        + enforced("requireMavenVersion", "[3.9,)")))
                .pom("a/pom.xml", Fixture.project("a", enforced("requireMavenVersion", "[4,)")));

        assertThat(tool(resolved(VENDORS), "maven"))
                .satisfies(one -> assertThat(one.version()).isEqualTo("3.9.16"))
                .satisfies(one -> assertThat(one.failure()).startsWith("[4,) is asked in a/pom"));
    }

    @Test
    void theWrappersUnzipBelongsToMaven() throws IOException {
        f.pom("pom.xml", Fixture.project("root", ""))
                .pom("mvnw", "")
                .pom(
                        WrapperProperties.FILE,
                        "distributionType=only-script\ndistributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.11/apache-maven-3.9.11-bin.zip\ndistributionSha256Sum="
                                + "a".repeat(64)
                                + "\n");

        assertThat(tool(resolved(VENDORS), "maven").findings()).containsExactly("package.unzip");
    }

    @Test
    void aPinnedJdkTheEnforcerRefusesIsAFailure() throws IOException {
        f.pom(
                "pom.xml",
                Fixture.project(
                        "root",
                        "<properties><x.url>%s</x.url><x.sha256>%s</x.sha256></properties>"
                                        .formatted(GRAALVM.formatted(ARCH), "a".repeat(64))
                                + enforced("requireJavaVersion", "[17,21)")));

        assertThat(tool(resolved(OFFLINE), "java"))
                .satisfies(one -> assertThat(one.version()).isEqualTo("25"))
                .satisfies(one -> assertThat(one.failure()).startsWith("[17,21) is asked in"));
    }

    @Test
    void twoModulesThatAskForTwoShfmtsAreAFailure() throws IOException {
        f.pom(
                        "pom.xml",
                        Fixture.project(
                                "root", "<modules><module>a</module></modules>" + shfmt("3.8.0")))
                .pom("a/pom.xml", Fixture.project("a", shfmt("3.9.0")));
        VendorFetch github =
                (route, uri) ->
                        """
                        {"tag_name":"v3.8.0","assets":[
                          {"name":"shfmt_v3.8.0_linux_amd64","digest":"sha256:%1$s",
                           "browser_download_url":"https://github.com/mvdan/sh/releases/download/v3.8.0/shfmt_v3.8.0_linux_amd64"},
                          {"name":"shfmt_v3.8.0_linux_arm64","digest":"sha256:%1$s",
                           "browser_download_url":"https://github.com/mvdan/sh/releases/download/v3.8.0/shfmt_v3.8.0_linux_arm64"}]}
                        """
                                .formatted("a".repeat(64));

        assertThat(tool(resolved(github), "shfmt"))
                .satisfies(one -> assertThat(one.version()).isEqualTo("3.8.0"))
                .satisfies(
                        one -> assertThat(one.failure()).startsWith("3.9.0 is asked in a/pom.xml"))
                .satisfies(one -> assertThat(one.asks()).hasSize(2));
    }

    private static String shfmt(String version) {
        return plugin(
                "com.diffplug.spotless",
                "spotless-maven-plugin",
                "<configuration><shell><shfmt><version>"
                        + version
                        + "</version></shfmt></shell></configuration>");
    }
}
