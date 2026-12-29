package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.properties;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: the image has no JDK or Maven, so no build can start in a task. */
class WhatTheImageInstallsTest extends DetectionCase {
    private static final String WRAPPER = ".mvn/wrapper/maven-wrapper.properties";
    private static final String ZIP =
            "distributionUrl=https\\://dl.example.org/apache-maven-3.9.15-bin.zip\n";
    private static final String ONLY_SCRIPT = "distributionType=only-script\n";
    private static final String DIGEST = "distributionSha256Sum=abc\n";

    @ParameterizedTest
    @CsvSource({"25, 25", "21, 21", "17, 17", "11, 11", "1.8, 8", "22, 25", "9, 11", "1.5, 8"})
    void theJdkIsTheLowestPackagedOneThatCompilesTheRelease(String written, String packaged)
            throws IOException {
        f.pom("pom.xml", project("child", properties("maven.compiler.release", written)));

        String key = "package.openjdk-" + packaged + "-jdk-headless";

        assertThat(only(key).value())
                .as("the name apt installs")
                .isEqualTo(key.substring("package.".length()));
        assertThat(only(key).part()).isEqualTo(Finding.Part.TOOLS);
        assertThat(only(key).line()).as("where the release is asked").isPositive();
        assertThat(only(key).unknown()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "17, 25, 25",
        "17, '[17,21)', 17",
        "17, '[21,25)', 21",
        "11, '[11,17)', 11",
        "11, '(,8],[21,)', 21",
        "8, '[11,16]', 11",
        "17, '(17,)', 17"
    })
    void theJdkMeetsTheCompilersLevelAndTheEnforcersRangeTogether(
            String release, String range, String packaged) throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        properties("maven.compiler.release", release) + requireJava(range)));

        assertThat(detect().findings())
                .as("a build that needs more than its bytecode's level stops at the enforcer")
                .filteredOn(x -> x.key().contains("-jdk"))
                .singleElement()
                .satisfies(
                        x -> {
                            assertThat(x.key())
                                    .isEqualTo("package.openjdk-" + packaged + "-jdk-headless");
                            assertThat(x.unknown()).as("it is packaged").isFalse();
                        });
    }

    @Test
    void theEnforcersFloorAboveTheReleaseIsTheJavaAskedFor() throws IOException {
        f.pom(
                "pom.xml",
                project("child", properties("maven.compiler.release", "17") + requireJava("25")));

        assertThat(only("maven.java.version").value())
                .as("the build asks for this JDK, the release only for its bytecode")
                .isEqualTo("25");
    }

    @ParameterizedTest
    @CsvSource({
        "21, '[11,17)', 21",
        "8, '[18,20]', 18",
        "8, '(,7]', 8",
        "21, '[17,21.0)', 21",
        "21, '[17,21.0.0)', 21",
        "21, '[21]', 21",
        "25, '[21,25]', 25",
        "25, '[21,25.0.1)', 25",
        "8, '(,1.8.0)', 8"
    })
    void limitsNoPackagedJdkMeetsAreUnknownAndNeverGuessed(
            String release, String range, String named) throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        properties("maven.compiler.release", release) + requireJava(range)));

        assertThat(only("package.openjdk-" + named + "-jdk-headless").unknown())
                .as("a JDK outside the range stops the build, however it is chosen")
                .isTrue();
    }

    @Test
    void limitsThatContradictEachOtherAnswerNoJavaAsKnown() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        properties("maven.compiler.release", "21") + requireJava("[11,17)")));

        assertThat(only("maven.java.version").unknown())
                .as("no JDK at all meets both, so none may read as asked for")
                .isTrue();
    }

    @Test
    void aRangeWithAGapAnswersTheJavaItReallyAllows() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        properties("maven.compiler.release", "11") + requireJava("(,8],[21,)")));

        assertThat(only("maven.java.version").value()).as("11 falls in the gap").isEqualTo("21");
    }

    @Test
    void aRuleOnlyAllowingBelowThePackagedOnesInstallsNoneOfThem() throws IOException {
        f.pom("pom.xml", project("child", requireJava("(,7]")));

        assertThat(detect().findings())
                .as("8 is what the rule forbids")
                .filteredOn(x -> x.key().contains("-jdk"))
                .singleElement()
                .satisfies(x -> assertThat(x.unknown()).isTrue());
    }

    @Test
    void aRuleTheBuildOverridesCountsAsItsOverride() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                        <build>
                          <pluginManagement><plugins><plugin>
                            <groupId>org.apache.maven.plugins</groupId>
                            <artifactId>maven-enforcer-plugin</artifactId>
                            <configuration><rules><requireJavaVersion>
                              <version>[17,18)</version>
                            </requireJavaVersion></rules></configuration>
                          </plugin></plugins></pluginManagement>
                          <plugins><plugin>
                            <groupId>org.apache.maven.plugins</groupId>
                            <artifactId>maven-enforcer-plugin</artifactId>
                            <configuration><rules><requireJavaVersion>
                              <version>21</version>
                            </requireJavaVersion></rules></configuration>
                          </plugin></plugins>
                        </build>
                        """));

        assertThat(only("package.openjdk-21-jdk-headless").unknown())
                .as("only the rule the build runs binds it")
                .isFalse();
    }

    @Test
    void theModuleThatDecidesTheJavaIsTheOneNamed() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                properties("maven.compiler.release", "11")
                                        + "<modules><module>m</module></modules>"))
                .pom("m/pom.xml", project("m", requireJava("(,8],[21,)")));

        assertThat(only("maven.java.version").file())
                .as("a person looks where the limit stands")
                .isEqualTo("m/pom.xml");
        assertThat(only("package.openjdk-21-jdk-headless").file()).isEqualTo("m/pom.xml");
    }

    @Test
    void aPomThatWentUnreadIsNamedBesideAKnownLevel() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                properties("maven.compiler.release", "17")
                                        + "<modules><module>m</module></modules>"))
                .pom("m/pom.xml", "<project><broken");

        assertThat(only("java.unread").note())
                .as("it may set a limit the JDK chosen does not meet")
                .contains("went unread");
    }

    @Test
    void aRuleOnlyManagedBindsAPluginTheBuildRuns() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                        <build>
                          <pluginManagement><plugins><plugin>
                            <groupId>org.apache.maven.plugins</groupId>
                            <artifactId>maven-enforcer-plugin</artifactId>
                            <configuration><rules><requireJavaVersion>
                              <version>21</version>
                            </requireJavaVersion></rules></configuration>
                          </plugin></plugins></pluginManagement>
                          <plugins><plugin>
                            <groupId>org.apache.maven.plugins</groupId>
                            <artifactId>maven-enforcer-plugin</artifactId>
                          </plugin></plugins>
                        </build>
                        """));

        assertThat(only("maven.java.version").value())
                .as("the model read holds pluginManagement apart; the build runs this rule")
                .isEqualTo("21");
    }

    @Test
    void aRuleNothingFillsInBesideAKnownLevelIsStillNamed() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        properties("maven.compiler.release", "17") + requireJava("${env.JDK}")));

        assertThat(only("maven.java.version").value()).as("what is known stays").isEqualTo("17");
        assertThat(only("java.unread").note())
                .as("the JDK chosen may still be too low")
                .contains("${env.JDK}");
    }

    @Test
    void anUpperLimitInOneModuleBindsTheReleaseOfAnother() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                "<modules><module>m</module></modules>"
                                        + properties("maven.compiler.release", "21")))
                .pom("m/pom.xml", project("m", requireJava("[17,21)")));

        assertThat(only("package.openjdk-21-jdk-headless").unknown())
                .as("the image holds one JDK, and it cannot meet both")
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"(,17]", "[,]", "(,)"})
    void anOpenStartTakesTheLowestPackagedInTheRange(String range) throws IOException {
        f.pom("pom.xml", project("child", requireJava(range)));

        assertThat(only("package.openjdk-8-jdk-headless").unknown())
                .as("nothing asks for more, and it is packaged")
                .isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "99999999999999999999",
        "'[99999999999999999999,)'",
        "not a version",
        "'[,'",
        "'[not-a-version]'",
        "'[foo,17]'",
        "'[17,foo]'",
        "'[21,17]'",
        "'[17,17)'"
    })
    void aVersionThatNamesNoJdkIsUnknownAndNeverGuessed(String written) throws IOException {
        f.pom("pom.xml", project("child", requireJava(written)));

        assertThat(only("maven.java.version").unknown())
                .as("neither a crash nor a default JDK that reads as asked for")
                .isTrue();
        assertThat(detect().findings())
                .as("a JDK named on a value that names none says it only stands in")
                .filteredOn(x -> x.key().contains("-jdk"))
                .isNotEmpty()
                .allMatch(x -> x.note().startsWith("stands in"));
    }

    private static String requireJava(String range) {
        return plugin(
                "org.apache.maven.plugins",
                "maven-enforcer-plugin",
                "<configuration><rules><requireJavaVersion><version>"
                        + range
                        + "</version></requireJavaVersion></rules></configuration>");
    }

    @Test
    void aReleaseAboveEveryPackagedJdkIsUnknownAndNeverGuessed() throws IOException {
        f.pom("pom.xml", project("child", properties("maven.compiler.release", "26")));

        assertThat(only("package.openjdk-26-jdk-headless").unknown())
                .as("an older JDK cannot compile it")
                .isTrue();
    }

    @Test
    void aPomAskingNoReleaseGetsTheDefaultJdk() throws IOException {
        f.pom("pom.xml", project("child", ""));

        assertThat(only("package.default-jdk-headless").value())
                .as("Maven runs on a JDK even when nothing names one")
                .isEqualTo("default-jdk-headless");
    }

    @Test
    void aReleaseFromAParentInTheLocalRepositoryIsTheMachines() throws IOException {
        f.localPom(
                        "org.example",
                        "above",
                        "1",
                        project("above", properties("maven.compiler.release", "25")))
                .pom("pom.xml", project("child", Fixture.parent("above", "")));

        assertThat(only("maven.java.version").origin())
                .as("another machine may hold another parent, or none")
                .isEqualTo(Finding.Origin.MACHINE);
        assertThat(only("package.openjdk-25-jdk-headless").origin())
                .as("the package stands where what asks for it stands")
                .isEqualTo(Finding.Origin.MACHINE);
    }

    @Test
    void aParentNotFoundMayAskARelease() throws IOException {
        f.pom("pom.xml", project("child", Fixture.parent("absent", "")));

        assertThat(only("maven.java.version").unknown())
                .as("the parent may name one, so nothing says none is asked")
                .isTrue();
    }

    private Unplaced notRead(String what) {
        return detect().unplaced().stream()
                .filter(x -> x.failure() && x.note().startsWith(what))
                .findFirst()
                .orElseThrow();
    }

    /** Harm prevented: the image holds a Maven with no JDK, which cannot start at all. */
    @Test
    void aParentNotFoundStillGetsTheHighestPackagedJdkAtItsLine() throws IOException {
        f.pom("pom.xml", project("child", Fixture.parent("absent", "")));
        Unplaced parent = notRead("org.example:absent:1");

        Finding jdk = standIn();

        assertThat(jdk.unknown()).as("installed, so Maven runs").isFalse();
        assertThat(List.of(jdk.file(), jdk.line()))
                .as("beside the parent that would say which")
                .isEqualTo(List.of(parent.file(), parent.line()));
        assertThat(List.of(only("maven.java.version").file(), only("maven.java.version").line()))
                .as("the unknown release stands there too")
                .isEqualTo(List.of(parent.file(), parent.line()));
        assertThat(jdk.note()).as("says what it stands in for").contains("org.example:absent:1");
    }

    @Test
    void aModuleThatCannotBeReadStillGetsAJdk() throws IOException {
        f.pom("pom.xml", project("child", "<modules><module>m</module></modules>"))
                .pom("m/pom.xml", "<project><broken");

        assertThat(only("maven.java.version").unknown())
                .as("the module may name one, so nothing says none is asked")
                .isTrue();
        assertThat(standIn().unknown()).as("Maven still needs a JDK").isFalse();
    }

    @Test
    void aMissingModuleStillGetsAJdkAtItsLine() throws IOException {
        f.pom("pom.xml", project("child", "<modules><module>gone</module></modules>"));
        Unplaced module = notRead("module gone");

        Finding jdk = standIn();

        assertThat(List.of(jdk.file(), jdk.line()))
                .as("beside the module that would say which")
                .isEqualTo(List.of(module.file(), module.line()));
    }

    /** Harm prevented: the stand-in points at a pom that was read, not at the one that was not. */
    @Test
    void aParentTheGuardRefusesIsWhereTheStandInStands() throws IOException {
        String large = "<!-- " + "x".repeat(PomGuard.MAX_POM_BYTES) + " -->";
        f.localPom("org.example", "large", "1", large + project("large", ""))
                .pom("pom.xml", project("child", Fixture.parent("large", "")));

        assertThat(standIn().file()).as("the refused parent").endsWith("large-1.pom");
    }

    @Test
    void aReleaseNothingFillsInStillGetsAJdk() throws IOException {
        f.pom("pom.xml", project("child", properties("maven.compiler.release", "${unset}")));

        assertThat(only("maven.java.version").unknown()).as("the release stays unknown").isTrue();
        assertThat(standIn().unknown()).as("Maven still needs a JDK").isFalse();
    }

    // The highest packaged JDK compiles every release a lower one does.
    private Finding standIn() {
        List<Finding> jdks =
                detect().findings().stream()
                        .filter(x -> x.key().matches("package\\.openjdk-\\d+-jdk-headless"))
                        .toList();
        assertThat(jdks).as("one JDK in %s", jdks).hasSize(1);
        int major = Integer.parseInt(jdks.get(0).value().replaceAll("\\D", ""));
        assertThat(major)
                .as("the highest packaged, at least the one a release of 25 gets")
                .isGreaterThanOrEqualTo(25);
        return jdks.get(0);
    }

    @Test
    void aWrapperThatRunsNeedsNoMavenPackage() throws IOException {
        f.pom("pom.xml", project("child", "")).pom(WRAPPER, ZIP).pom("mvnw", "");

        assertThat(detect().findings())
                .as("the wrapper fetches its own, and a packaged one is another version")
                .noneMatch(x -> x.key().equals("package.maven"));
    }

    @Test
    void wrapperPropertiesWithoutItsScriptStillNeedAMavenPackage() throws IOException {
        f.pom("pom.xml", project("child", "")).pom(WRAPPER, ZIP);

        assertThat(only("package.maven").file())
                .as("nothing runs the wrapper, so mvn does")
                .isEqualTo(WRAPPER);
    }

    @Test
    void noWrapperNeedsAMavenPackageAndSaysWhatThePomAsks() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.apache.maven.plugins",
                                "maven-enforcer-plugin",
                                """
                                <executions><execution><configuration><rules><requireMavenVersion>
                                  <version>[3.9,)</version>
                                </requireMavenVersion></rules></configuration></execution></executions>
                                """)));

        Finding maven = only("package.maven");

        assertThat(maven.value()).isEqualTo("maven");
        assertThat(maven.line())
                .as("where the version is asked")
                .isEqualTo(only("maven.version").line());
        assertThat(maven.note()).as("a packaged one may not meet it").contains("[3.9,)");
    }

    @Test
    void aScriptOnlyWrapperCheckingAZipNeedsUnzip() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(WRAPPER, "# pinned\n" + ONLY_SCRIPT + ZIP + DIGEST)
                .pom("mvnw", "");

        assertThat(only("package.unzip").file()).isEqualTo(WRAPPER);
        assertThat(only("package.unzip").line()).as("the URL's line").isEqualTo(3);
    }

    @Test
    void aScriptOnlyWrapperWrittenWithSpacesNeedsUnzipToo() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        WRAPPER,
                        "distributionType = only-script\n" + ZIP + "distributionSha256Sum : abc\n")
                .pom("mvnw", "");

        assertThat(only("package.unzip").line())
                .as("the wrapper checks the zip's digest whatever the separator")
                .isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"no digest,true,false", "no script type,false,true"})
    void aWrapperThatCanDoWithoutUnzipNamesNone(String why, boolean onlyScript, boolean digest)
            throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(WRAPPER, (onlyScript ? ONLY_SCRIPT : "") + ZIP + (digest ? DIGEST : ""))
                .pom("mvnw", "");

        assertThat(detect().findings()).as(why).noneMatch(x -> x.key().equals("package.unzip"));
    }

    @Test
    void aWrapperFetchingATarballNeedsNoUnzip() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        WRAPPER,
                        ONLY_SCRIPT
                                + "distributionUrl=https\\://dl.example.org/apache-maven-3.9.15-bin.tar.gz\n"
                                + DIGEST)
                .pom("mvnw", "");

        assertThat(detect().findings())
                .as("tar is in the image already")
                .noneMatch(x -> x.key().equals("package.unzip"));
    }

    @Test
    void aReactorInstallsOneJdkTheHighestItAsks() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                "<modules><module>m</module></modules>"
                                        + properties("maven.compiler.release", "17")))
                .pom("m/pom.xml", project("m", properties("maven.compiler.release", "25")));

        assertThat(detect().findings())
                .extracting(Finding::key)
                .as("two would be a choice the image does not make")
                .filteredOn(key -> key.contains("-jdk"))
                .containsExactly("package.openjdk-25-jdk-headless");
    }
}
