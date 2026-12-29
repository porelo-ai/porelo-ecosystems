package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;
import org.fuin.porelo.forge.http.Route;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a project gets a distribution's version, or no tool at all. */
class ToolResolverTest {
    private static final String OTHER = "e".repeat(64);
    private static final String SHA256 = "a".repeat(64);
    private static final String DIST =
            "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/";

    private final Map<String, String> answers = new HashMap<>();
    private final List<Finding> asked = new ArrayList<>();
    private final ToolResolver resolver =
            new ToolResolver(
                    (route, uri) -> {
                        String answer = answers.get(uri.toString());
                        if (answer == null) {
                            throw new IOException("offline");
                        }
                        return answer;
                    });

    private static Finding finding(String key, String value, boolean unknown) {
        return new Finding(
                Finding.Part.TOOLS,
                key,
                value,
                "pom.xml",
                7,
                Finding.Origin.CHECKOUT,
                unknown,
                "what Detect said");
    }

    private void temurin(int major) {
        answers.put(
                "https://api.adoptium.net/v3/assets/latest/"
                        + major
                        + "/hotspot?image_type=jdk&os=linux&vendor=eclipse",
                """
                [{"binary":{"architecture":"x64",
                   "package":{"checksum":"%1$s","link":"https://github.com/j%3$d.tgz"}},
                  "version":{"openjdk_version":"%3$d.0.6+8-LTS","semver":"%3$d.0.6+8.0.LTS"}},
                 {"binary":{"architecture":"aarch64",
                   "package":{"checksum":"%2$s","link":"https://github.com/j%3$d-arm64.tgz"}},
                  "version":{"openjdk_version":"%3$d.0.6+8-LTS","semver":"%3$d.0.6+8.0.LTS"}}]
                """
                        .formatted(SHA256, OTHER, major));
    }

    private void maven() {
        answers.put(
                DIST + "maven-metadata.xml",
                "<metadata><versioning><versions><version>3.9.16</version>"
                        + "<version>4.0.0-rc-7</version></versions></versioning></metadata>");
        answers.put(
                DIST + "3.9.16/apache-maven-3.9.16-bin.tar.gz.sha512", "b".repeat(128) + "  x\n");
    }

    private void graalvm(int major) {
        answers.put(
                "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=1",
                """
                [{"prerelease":false,"draft":false,"assets":[
                  {"name":"graalvm-community-jdk-%di6-%d.0.5.1_linux-x64_bin.tar.gz",
                   "browser_download_url":"https://github.com/g.tgz","digest":"sha256:%s"},
                  {"name":"graalvm-community-jdk-%di6-%d.0.5.1_linux-aarch64_bin.tar.gz",
                   "browser_download_url":"https://github.com/g-arm64.tgz","digest":"sha256:%s"}]}]
                """
                        .formatted(major, major, SHA256, major, major, OTHER));
    }

    private Finding only(List<Finding> all, String key) {
        assertThat(all)
                .as("one finding under " + key)
                .filteredOn(f -> f.key().equals(key))
                .hasSize(1);
        return all.stream().filter(f -> f.key().equals(key)).findFirst().orElseThrow();
    }

    /** Harm prevented: the draft hides that the vendor only asked to wait. */
    @Test
    void theNoteOfAToolNotFoundSaysWhatTheVendorAnswered() {
        asked.add(finding("package.openjdk-21-jdk-headless", "openjdk-21-jdk-headless", false));
        asked.add(finding("maven.java.version", "21", false));
        String said = "api.adoptium.net answered 429: too many; asked to wait 30 s";
        VendorFetch refusing =
                new VendorFetch() {
                    @Override
                    public String text(Route route, URI uri) {
                        throw new AssertionError("asked by answer alone");
                    }

                    @Override
                    public String answer(Route route, URI uri) {
                        throw new ToolUnavailable(said);
                    }
                };

        assertThat(
                        only(
                                        new ToolResolver(refusing)
                                                .resolve(asked, List.of())
                                                .findings(),
                                        "package.openjdk-21-jdk-headless")
                                .note())
                .as("the vendor's words, after what Detect said")
                .contains("what Detect said")
                .endsWith(said);
    }

    @Test
    void theJdkPackageGivesWayToItsExactLinesAndPaths() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "openjdk-21-jdk-headless", false));
        temurin(21);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all)
                .as("the package would be a second JDK")
                .noneMatch(f -> f.key().startsWith("package."));
        assertThat(only(all, "run.1-java-21").value())
                .as("the vendor's own")
                .contains("https://github.com/j21.tgz");
        assertThat(only(all, "run.1-java-21").note())
                .as("names what it fetched")
                .contains("21.0.6+8");
        assertThat(only(all, "env.JAVA_HOME").value())
                .as("a build's plugin may need it")
                .isEqualTo("/opt/java-21");
        assertThat(only(all, "env.JDK_HOME").value())
                .as("what else may read")
                .isEqualTo("/opt/java-21");
        assertThat(only(all, "env.JRE_HOME").value())
                .as("what else may read")
                .isEqualTo("/opt/java-21");
        assertThat(only(all, "maven.java.version").value())
                .as("what was asked stays")
                .isEqualTo("21");
    }

    @Test
    void aJavaNobodyAskedForIsStillAJdk() {
        asked.add(finding("package.default-jdk-headless", "default-jdk-headless", false));
        temurin(25);

        assertThat(only(resolver.resolve(asked, List.of()).findings(), "run.1-java-25").value())
                .as("Maven runs on a JDK")
                .contains("j25.tgz");
    }

    @Test
    void aVendorsFailureKeepsThePackageAndSaysWhatWasAsked() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "openjdk-21-jdk-headless", false));

        Finding kept =
                only(
                        resolver.resolve(asked, List.of()).findings(),
                        "package.openjdk-21-jdk-headless");

        assertThat(kept.value())
                .as("a distribution's JDK beats none")
                .isEqualTo("openjdk-21-jdk-headless");
        assertThat(kept.note())
                .as("what was asked")
                .contains("Java 21")
                .contains("what Detect said");
    }

    @Test
    void limitsNoJdkMeetsFetchNoGraalvmEither() {
        asked.add(finding("maven.java.version", "", true));
        asked.add(finding("package.openjdk-21-jdk-headless", "", true));
        asked.add(finding("graalvm.version", "", false));
        graalvm(25);

        assertThat(resolver.resolve(asked, List.of()).findings())
                .as("no JDK is known to take a GraalVM for")
                .noneMatch(f -> f.key().startsWith("run.2-graalvm"));
    }

    @Test
    void aJavaThatIsNoMajorFetchesNothingForIt() {
        asked.add(finding("maven.java.version", "1.8", false));
        asked.add(finding("package.openjdk-8-jdk-headless", "openjdk-8-jdk-headless", false));
        temurin(25);

        assertThat(resolver.resolve(asked, List.of()).findings())
                .as("never a JDK it did not ask, and no crash")
                .isEqualTo(asked);
    }

    @Test
    void aGraalvmNotFoundIsSaidAsUnknown() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "x", false));
        asked.add(finding("graalvm.version", "", false));
        temurin(21);

        Finding kept = only(resolver.resolve(asked, List.of()).findings(), "graalvm.version");

        assertThat(kept.unknown()).as("no package stands in for it").isTrue();
        assertThat(kept.note()).as("what was asked").contains("GraalVM for Java 21");
    }

    @Test
    void aMavenWithNoRangeReadsPlainlyWhenNotFound() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "x", false));
        asked.add(finding("package.maven", "maven", false));
        temurin(21);

        assertThat(only(resolver.resolve(asked, List.of()).findings(), "package.maven").note())
                .as("what was asked")
                .contains("; Maven was asked");
    }

    @Test
    void limitsNoJdkMeetsFetchNothing() {
        asked.add(finding("maven.java.version", "", true));
        asked.add(finding("package.openjdk-21-jdk-headless", "", true));
        temurin(25);

        assertThat(resolver.resolve(asked, List.of()).findings())
                .as("what Detect left unknown stays")
                .isEqualTo(asked);
    }

    @Test
    void mavenWithoutAWrapperIsFetchedInTheRange() {
        asked.add(finding("maven.version", "[3.9,)", false));
        asked.add(finding("package.maven", "maven", false));
        maven();

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all)
                .as("3.8.7 would stop the build")
                .noneMatch(f -> f.key().equals("package.maven"));
        assertThat(only(all, "run.3-maven").value())
                .as("the stable one")
                .contains("3.9.16")
                .doesNotContain("rc");
        assertThat(only(all, "env.MAVEN_HOME").value()).as("its home").isEqualTo("/opt/maven");
    }

    private static final String MIRROR = "https://repo.example.org/maven/";

    private void mavenThroughTheMirror() {
        String dist = MIRROR + "org/apache/maven/apache-maven/";
        answers.put(
                dist + "maven-metadata.xml",
                "<metadata><versioning><versions><version>3.9.16</version>"
                        + "</versions></versioning></metadata>");
        answers.put(
                dist + "3.9.16/apache-maven-3.9.16-bin.tar.gz.sha512", "c".repeat(128) + "  x\n");
    }

    private void mirror(String mirrorOf, String url) {
        asked.add(finding("repository.inhouse", url, false));
        asked.add(finding("extension.mirrorOf.inhouse", mirrorOf, false));
        asked.add(finding("package.maven", "maven", false));
    }

    /**
     * Harm prevented: the image is built where only the person's mirror is reachable, and fails.
     */
    @Test
    void aMirrorTakingCentralServesMavenAndItsDigest() {
        mirror("*", "https://repo.example.org/maven");
        mavenThroughTheMirror();

        String line = only(resolver.resolve(asked, List.of()).findings(), "run.3-maven").value();

        assertThat(line)
                .as("fetched from the mirror and checked against the mirror's digest")
                .contains(MIRROR + "org/apache/maven/apache-maven/3.9.16/")
                .contains("c".repeat(128))
                .doesNotContain("repo.maven.apache.org");
    }

    @Test
    void aMirrorNotTakingCentralLeavesMavenAtCentral() {
        mirror("*,!central", "https://repo.example.org/maven");
        maven();

        assertThat(only(resolver.resolve(asked, List.of()).findings(), "run.3-maven").value())
                .as("central is reached as it is")
                .contains(DIST);
    }

    /** Harm prevented: a URL from the person's settings breaks out of the image's shell line. */
    @Test
    void aMirrorUrlThatIsNotPlainHttpsIsNotUsed() {
        mirror("*", "https://repo.example.org/m';touch x;'");
        maven();

        assertThat(only(resolver.resolve(asked, List.of()).findings(), "run.3-maven").value())
                .as("the mirror is passed over")
                .contains(DIST)
                .doesNotContain("touch");
    }

    /** Harm prevented: resolve stops on a mirror address no request can be built from. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://repo.example.org:99999/maven",
                "https://repo.example.org:0/maven",
                "https://repo.example.org/maven%"
            })
    void aMirrorAddressThatCannotBeFetchedIsNotUsed(String url) {
        mirror("*", url);
        maven();

        assertThat(only(resolver.resolve(asked, List.of()).findings(), "run.3-maven").value())
                .contains(DIST);
    }

    /** Harm prevented: Maven is fetched from a mirror the person's Maven never asks for it. */
    @Test
    void theMirrorNamingCentralWinsOverAnEarlierPattern() {
        asked.add(finding("repository.any", "https://any.example.org/m", false));
        asked.add(finding("extension.mirrorOf.any", "*", false));
        mirror("central", "https://repo.example.org/maven");
        mavenThroughTheMirror();

        assertThat(only(resolver.resolve(asked, List.of()).findings(), "run.3-maven").value())
                .contains(MIRROR);
    }

    @Test
    void theMirrorTakingCentralFirstIsTheOneOrNone() {
        asked.add(finding("repository.first", "http://first.example.org/m", false));
        asked.add(finding("extension.mirrorOf.first", "central,other", false));
        mirror("*", "https://repo.example.org/maven");
        maven();
        mavenThroughTheMirror();

        assertThat(only(resolver.resolve(asked, List.of()).findings(), "run.3-maven").value())
                .as("the person's Maven takes the first, which cannot stand in a line")
                .contains(DIST)
                .doesNotContain(MIRROR);
    }

    @Test
    void aWrapperKeepsItsPriorityForMaven() {
        asked.add(finding("maven.version", "3.9.15", false));
        maven();

        assertThat(resolver.resolve(asked, List.of()).findings())
                .as("the wrapper fetches its own")
                .noneMatch(f -> f.key().equals("run.3-maven"));
    }

    @Test
    void oneVendorsFailureCostsOnlyItsTool() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "x", false));
        asked.add(finding("package.maven", "maven", false));
        asked.add(finding("graalvm.version", "", false));
        temurin(21);
        maven();

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all)
                .as("GitHub's limit leaves Java and Maven exact")
                .anyMatch(f -> f.key().equals("run.1-java-21"))
                .anyMatch(f -> f.key().equals("run.3-maven"))
                .noneMatch(f -> f.key().startsWith("run.2-graalvm"));
        assertThat(only(all, "graalvm.version").note()).as("said").contains("GraalVM for Java 21");
    }

    @Test
    void aNativeBuildGetsGraalvmBesideItsJdk() {
        asked.add(finding("maven.java.version", "25", false));
        asked.add(finding("package.openjdk-25-jdk-headless", "x", false));
        asked.add(finding("graalvm.version", "", false));
        temurin(25);
        graalvm(25);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(only(all, "run.2-graalvm-25").value())
                .as("only what it adds goes on the path")
                .contains("[ -e /usr/local/bin/");
        assertThat(only(all, "env.GRAALVM_HOME").value())
                .as("its home")
                .isEqualTo("/opt/graalvm-25");
        assertThat(only(all, "env.JAVA_HOME").value())
                .as("the project's JDK stays")
                .isEqualTo("/opt/java-25");
    }

    /** Harm prevented: GraalVM's java stands on the path before the distribution's JDK. */
    @Test
    void noGraalvmIsFetchedBesideAJdkThatWasNot() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "openjdk-21-jdk-headless", false));
        asked.add(finding("graalvm.version", "", false));
        graalvm(21);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all)
                .as("nothing would be there for it to stand beside")
                .noneMatch(f -> f.key().startsWith("run."));
        assertThat(only(all, "graalvm.version").unknown()).as("left to the person").isTrue();
        assertThat(only(all, "graalvm.version").note()).as("said").contains("GraalVM for Java 21");
    }

    @Test
    void theLinesStandWhereTheToolWasAsked() {
        asked.add(finding("package.maven", "maven", false));
        maven();

        Finding line = only(resolver.resolve(asked, List.of()).findings(), "run.3-maven");

        assertThat(line.file()).as("a person looks there").isEqualTo("pom.xml");
        assertThat(line.line()).as("its line").isEqualTo(7);
        assertThat(line.unknown()).as("known").isFalse();
    }

    /** Harm prevented: GraalVM's own java stands on the path in place of the project's JDK. */
    @Test
    void theJdksLinesComeBeforeGraalvmsInTheOrderPoreloJoinsThem() {
        asked.add(finding("maven.java.version", "25", false));
        asked.add(finding("package.openjdk-25-jdk-headless", "x", false));
        asked.add(finding("graalvm.version", "", false));
        asked.add(finding("package.maven", "maven", false));
        temurin(25);
        graalvm(25);
        maven();

        // Porelo joins run.<name> in the order of the names.
        List<String> joined =
                resolver.resolve(asked, List.of()).findings().stream()
                        .filter(f -> f.key().startsWith("run."))
                        .sorted(java.util.Comparator.comparing(Finding::key))
                        .map(Finding::value)
                        .toList();

        assertThat(joined).as("each tool's lines").hasSize(5);
        assertThat(joined.subList(0, 2))
                .as("both are unpacked before either is linked")
                .allMatch(line -> line.contains("tar xzf"))
                .noneMatch(line -> line.contains("/usr/local/bin"));
        assertThat(joined.get(2))
                .as("the JDK links its commands first")
                .isEqualTo("RUN ln -sf /opt/java-25/bin/* /usr/local/bin/");
        assertThat(joined.get(3))
                .as("GraalVM then links only what the JDK has not")
                .contains("/opt/graalvm-25/bin/*")
                .doesNotContain("ln -sf");
        assertThat(joined.get(4)).as("Maven's, in any place").contains("/opt/maven");
    }

    private void shfmt(String version) {
        answers.put(
                "https://api.github.com/repos/mvdan/sh/releases/tags/v" + version,
                """
                {"tag_name":"v%s","prerelease":false,"draft":false,"assets":[
                  {"name":"shfmt_v%s_linux_amd64","digest":"sha256:%s",
                   "browser_download_url":"https://github.com/mvdan/sh/releases/download/v%s/shfmt_v%s_linux_amd64"},
                  {"name":"shfmt_v%s_linux_arm64","digest":"sha256:%s",
                   "browser_download_url":"https://github.com/mvdan/sh/releases/download/v%s/shfmt_v%s_linux_arm64"}]}
                """
                        .formatted(
                                version, version, SHA256, version, version, version, OTHER, version,
                                version));
    }

    /** Harm prevented: one committed file serves half of a team, or checks the wrong digest. */
    @Test
    void eachLineHoldsBothProcessorsArchivesWithTheirOwnDigests() {
        asked.add(finding("maven.java.version", "25", false));
        asked.add(finding("package.openjdk-25-jdk-headless", "x", false));
        asked.add(finding("graalvm.version", "", false));
        asked.add(finding("shfmt.version", "3.12.0", false));
        temurin(25);
        graalvm(25);
        shfmt("3.12.0");

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        String shfmt = "https://github.com/mvdan/sh/releases/download/v3.12.0/shfmt_v3.12.0_linux_";
        Map.of(
                        "run.1-java-25",
                        List.of("https://github.com/j25.tgz", "https://github.com/j25-arm64.tgz"),
                        "run.1-graalvm-25",
                        List.of("https://github.com/g.tgz", "https://github.com/g-arm64.tgz"),
                        "run.4-shfmt",
                        List.of(shfmt + "amd64", shfmt + "arm64"))
                .forEach(
                        (key, urls) ->
                                assertThat(only(all, key).value())
                                        .as(key)
                                        .contains(
                                                "x86_64) url='%s'; sum='%s';"
                                                        .formatted(urls.getFirst(), SHA256),
                                                "aarch64) url='%s'; sum='%s';"
                                                        .formatted(urls.getLast(), OTHER)));
        assertThat(only(all, "maven.java.version").note())
                .as("nothing to tell where both get the same")
                .isEqualTo("what Detect said");
    }

    /** Harm prevented: a person on arm64 confirms a file whose image never builds there. */
    @Test
    void aToolWithoutAnArm64ArchiveSaysSoAtTheToolBeforeItIsConfirmed() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "x", false));
        temurin(21);
        answers.replaceAll((address, answer) -> answer.replace("aarch64", "riscv64"));

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(only(all, "maven.java.version").note())
                .as("the note beside the tool")
                .contains(
                        "Temurin 21.0.6+8-LTS for Java 21",
                        "on arm64 the image build ends: Temurin names no JDK 21 for arm64");
        assertThat(only(all, "run.1-java-21").value())
                .as("and the line says it again")
                .contains("aarch64) echo 'Temurin names no JDK 21 for arm64' >&2; exit 1 ;;");
    }

    /** Harm prevented: Spotless fails every script on an shfmt of another version, or none. */
    @Test
    void aPinnedShfmtIsFetchedAtExactlyThatVersion() {
        asked.add(finding("shfmt.version", "3.12.0", false));
        shfmt("3.12.0");

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(only(all, "run.4-shfmt").value())
                .as("the pinned release's binary, checked by its digest")
                .contains("/download/v3.12.0/shfmt_v3.12.0_linux_amd64")
                .contains(SHA256)
                .contains("/usr/local/bin/shfmt");
        assertThat(only(all, "run.4-shfmt").line()).as("where the pin stands").isEqualTo(7);
        assertThat(only(all, "shfmt.version").value())
                .as("what was asked stays")
                .isEqualTo("3.12.0");
    }

    /** Harm prevented: a distribution's shfmt of another version stands in for the pinned one. */
    @Test
    void aShfmtNotFoundIsUnknownAndNothingStandsIn() {
        asked.add(finding("shfmt.version", "3.12.0", false));

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all)
                .as("no line and no package of another version")
                .noneMatch(f -> f.key().equals("run.4-shfmt") || f.key().equals("package.shfmt"));
        assertThat(only(all, "shfmt.version").unknown())
                .as("the person reads that it is missing")
                .isTrue();
        assertThat(only(all, "shfmt.version").note())
                .as("what was asked")
                .contains("shfmt 3.12.0 was asked");
    }

    /** Harm prevented: a version nobody read is fetched as if it were the pin. */
    @Test
    void anUnknownShfmtAsksTheVendorNothing() {
        asked.add(finding("shfmt.version", "", true));
        shfmt("3.12.0");

        assertThat(resolver.resolve(asked, List.of()).findings())
                .as("what Detect left unknown stays")
                .isEqualTo(asked);
    }

    private static final String PINNED_GRAAL =
            "https://github.com/graalvm/graalvm-ce-builds/releases/download/graal-25.6.5.1/"
                    + "graalvm-community-jdk-25i6-25.0.5.1_linux-x64_bin.tar.gz";
    private static final String PINNED_OPEN_GRAAL =
            "https://github.com/graalvm/graalvm-ce-builds/releases/download/graal-25.5.5.0.3/"
                    + "graalvm-community-jdk-25i5-25.0.5.0.3_linux-x64_bin.tar.gz";
    private static final String PINNED_TEMURIN_21 =
            "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.4%2B7/"
                    + "OpenJDK21U-jdk_x64_linux_hotspot_21.0.4_7.tar.gz";
    private static final String PINNED_TEMURIN_25 =
            "https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/"
                    + "OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz";

    private static Finding pin(String name, String url) {
        return finding("jdk.pin." + name, url + " " + "c".repeat(64), false);
    }

    /** Harm prevented: the task builds with another JDK than the one the checkout pins. */
    @Test
    void aPinnedGraalvmIsTheJdkAndNoVendorIsAsked() {
        asked.add(finding("maven.java.version", "25", false));
        asked.add(finding("package.openjdk-25-jdk-headless", "x", false));
        asked.add(finding("graalvm.version", "", false));
        asked.add(pin("g", PINNED_GRAAL));
        graalvm(25);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(only(all, "run.1-graalvm-25.0.5.1").value())
                .as("the pinned archive, checked against the pinned digest")
                .contains(PINNED_GRAAL)
                .contains("c".repeat(64));
        assertThat(only(all, "env.JAVA_HOME").value()).isEqualTo("/opt/graalvm-25.0.5.1");
        assertThat(only(all, "env.GRAALVM_HOME").value())
                .as("the pinned JDK is the GraalVM")
                .isEqualTo("/opt/graalvm-25.0.5.1");
        assertThat(all)
                .as("no second GraalVM and no distribution JDK")
                .noneMatch(f -> f.key().startsWith("run.2-graalvm"))
                .noneMatch(f -> f.key().startsWith("package.openjdk-"));
    }

    /** Harm prevented: with no release asked, nothing tells the person what arm64 lacks. */
    @Test
    void whatArm64LacksIsSaidThoughNoReleaseIsAsked() {
        asked.add(finding("package.default-jdk-headless", "default-jdk-headless", false));
        temurin(25);
        answers.replaceAll((address, answer) -> answer.replace("aarch64", "riscv64"));

        assertThat(only(resolver.resolve(asked, List.of()).findings(), "maven.java.version").note())
                .as("the tool that stands for the JDK taken")
                .contains("on arm64 the image build ends");
    }

    /** Harm prevented: an arm64 machine silently builds with a JDK the pom does not pin. */
    @Test
    void aPinForX64AloneEndsTheBuildOnArm64WithTheReason() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "x", false));
        asked.add(pin("t", PINNED_TEMURIN_21));
        temurin(21);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(only(all, "run.1-java-21.0.4-7").value())
                .as("nothing is put in its place")
                .contains("aarch64) echo 'the pom pins no JDK for arm64' >&2; exit 1 ;;");
        assertThat(only(all, "jdk.pin.t").note())
                .as("said at the pin")
                .contains("on arm64 the image build ends: the pom pins no JDK for arm64");
    }

    /** Harm prevented: a pom that serves both processors gets no JDK, as if it pinned two. */
    @Test
    void thePinsOfOneJdkForEachProcessorMakeOneLine() {
        String arm64 = PINNED_TEMURIN_21.replace("x64", "aarch64");
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "x", false));
        asked.add(pin("arm", arm64));
        asked.add(pin("intel", PINNED_TEMURIN_21));

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(only(all, "run.1-java-21.0.4-7").value())
                .as("each at its own processor, in whatever order the pom names them")
                .contains(
                        "x86_64) url='" + PINNED_TEMURIN_21 + "'", "aarch64) url='" + arm64 + "'");
        assertThat(only(all, "jdk.pin.arm").unknown()).as("settled").isFalse();
    }

    /** Harm prevented: a checkout's pin installs a GraalVM whose Base64 decoder runs data. */
    @Test
    void aPinnedGraalvmOpenToJava4ShellGivesWayToTheVendorsNewest() {
        asked.add(finding("maven.java.version", "25", false));
        asked.add(finding("package.openjdk-25-jdk-headless", "x", false));
        asked.add(finding("graalvm.version", "", false));
        asked.add(pin("g", PINNED_OPEN_GRAAL));
        temurin(25);
        graalvm(25);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all)
                .as("the open archive is installed nowhere")
                .noneMatch(f -> f.value().contains(PINNED_OPEN_GRAAL));
        assertThat(only(all, "jdk.pin.g").note())
                .as("the draft says why the pin is not taken")
                .contains("Java4Shell");
        assertThat(only(all, "run.2-graalvm-25").note())
                .as("GraalVM's newest fixed release stands in")
                .contains("25.0.5.1");
    }

    /** Harm prevented: GraalVM's newest release, still open, is installed into a task. */
    @Test
    void anOpenNewestGraalvmLeavesItUnknown() {
        asked.add(finding("maven.java.version", "25", false));
        asked.add(finding("package.openjdk-25-jdk-headless", "x", false));
        asked.add(finding("graalvm.version", "", false));
        temurin(25);
        answers.put(
                "https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=5&page=1",
                """
                [{"prerelease":false,"draft":false,"assets":[
                  {"name":"graalvm-community-jdk-25i5-25.0.5.0.3_linux-x64_bin.tar.gz",
                   "browser_download_url":"https://github.com/g.tgz","digest":"sha256:%s"}]}]
                """
                        .formatted(SHA256));

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all).as("not installed").noneMatch(f -> f.key().startsWith("run.2-graalvm"));
        assertThat(only(all, "graalvm.version"))
                .as("unknown, and the draft says why")
                .satisfies(
                        f -> {
                            assertThat(f.unknown()).isTrue();
                            assertThat(f.note()).contains("Java4Shell");
                        });
    }

    /** Harm prevented: a distribution's JDK, as open as the vendor's refused one, stands in. */
    @ParameterizedTest
    @CsvSource({"'25', package.openjdk-25-jdk-headless", "'', package.default-jdk-headless"})
    void anOpenNewestTemurinLeavesTheJdkUnknown(String java, String packageKey) {
        if (!java.isEmpty()) {
            asked.add(finding("maven.java.version", java, false));
        }
        asked.add(finding(packageKey, packageKey.substring("package.".length()), false));
        answers.put(
                "https://api.adoptium.net/v3/assets/latest/25/hotspot?image_type=jdk"
                        + "&os=linux&vendor=eclipse",
                """
                [{"binary":{"architecture":"x64","package":{"checksum":"%s","link":"https://github.com/j25.tgz"}},
                  "version":{"openjdk_version":"25.0.5+11-LTS","semver":"25.0.5+11.0.LTS"}}]
                """
                        .formatted(SHA256));

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all).as("no JDK installed").noneMatch(f -> f.key().startsWith("run."));
        assertThat(only(all, packageKey))
                .as("no package in its stead, and the draft says why")
                .satisfies(
                        f -> {
                            assertThat(f.unknown()).isTrue();
                            assertThat(f.value()).isEmpty();
                            assertThat(f.note()).contains("Java4Shell");
                        });
    }

    @Test
    void aPinAboveTheAskedReleaseIsTaken() {
        asked.add(finding("maven.java.version", "17", false));
        asked.add(finding("package.openjdk-17-jdk-headless", "x", false));
        asked.add(pin("t", PINNED_TEMURIN_21));
        temurin(17);

        assertThat(
                        only(resolver.resolve(asked, List.of()).findings(), "run.1-java-21.0.4-7")
                                .value())
                .as("a JDK builds lower releases")
                .contains(PINNED_TEMURIN_21);
    }

    /** Harm prevented: a JDK that cannot build the release asked is installed. */
    @Test
    void aPinBelowTheAskedReleaseIsNotTaken() {
        asked.add(finding("maven.java.version", "25", false));
        asked.add(finding("package.openjdk-25-jdk-headless", "x", false));
        asked.add(pin("t", PINNED_TEMURIN_21));
        temurin(25);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(only(all, "run.1-java-25").value()).contains("https://github.com/j25.tgz");
        assertThat(only(all, "jdk.pin.t").note()).as("said why").contains("Java 25");
    }

    @Test
    void aPinIsTakenWhenNoPlainReleaseIsAsked() {
        asked.add(finding("maven.java.version", "", true));
        asked.add(finding("package.default-jdk-headless", "", true));
        asked.add(pin("t", PINNED_TEMURIN_21));

        assertThat(
                        only(resolver.resolve(asked, List.of()).findings(), "run.1-java-21.0.4-7")
                                .value())
                .as("the pin names the JDK outright")
                .contains(PINNED_TEMURIN_21);
    }

    /** Harm prevented: one of two pins is picked as if it were the build's. */
    @Test
    void twoPinsLeaveTheJdkUnknown() {
        asked.add(finding("maven.java.version", "21", false));
        asked.add(finding("package.openjdk-21-jdk-headless", "x", false));
        asked.add(pin("a", PINNED_TEMURIN_21));
        asked.add(pin("b", PINNED_TEMURIN_25));
        temurin(21);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(all)
                .as("neither pin nor the vendor's newest is installed in its stead")
                .noneMatch(f -> f.key().startsWith("run."));
        assertThat(only(all, "jdk.pin.a").unknown()).isTrue();
        assertThat(only(all, "jdk.pin.b").unknown()).isTrue();
    }

    @Test
    void aTemurinPinBesideANativeBuildKeepsGraalvm() {
        asked.add(finding("maven.java.version", "25", false));
        asked.add(finding("package.openjdk-25-jdk-headless", "x", false));
        asked.add(finding("graalvm.version", "", false));
        asked.add(pin("t", PINNED_TEMURIN_25));
        graalvm(25);

        List<Finding> all = resolver.resolve(asked, List.of()).findings();

        assertThat(only(all, "run.1-java-25.0.5.1-2").value()).contains(PINNED_TEMURIN_25);
        assertThat(all).anyMatch(f -> f.key().startsWith("run.2-graalvm"));
    }
}
