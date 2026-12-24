package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.parent;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a profile's tools are missing unsaid when the build's command turns it on. */
class ProfilesLeftOffTest extends DetectionCase {
    private static final String NATIVE_PROFILE =
            """
              <profiles><profile>
                <id>native</id>
                <build><plugins><plugin>
                  <groupId>org.graalvm.buildtools</groupId>
                  <artifactId>native-maven-plugin</artifactId>
                </plugin></plugins></build>
              </profile></profiles>
            """;

    @Test
    void aNativeProfileLeftOffIsNamedWithWhatItNeeds() throws IOException {
        f.pom("pom.xml", project("child", NATIVE_PROFILE));

        Detection detection = detect();

        assertThat(detection.findings())
                .as("a profile the build may not run installs nothing")
                .noneMatch(x -> x.key().equals("graalvm.version"))
                .noneMatch(x -> x.key().equals("package.gcc"));
        assertThat(detection.unplaced())
                .as("named once, at the plugin's line")
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.file()).as("where it stands").isEqualTo("pom.xml");
                            assertThat(u.line())
                                    .as("the plugin's line")
                                    .isEqualTo(lineOf(project("child", NATIVE_PROFILE)));
                            assertThat(u.note())
                                    .as("which profile, how it is turned on, what it needs")
                                    .contains("profile native")
                                    .contains("-Pnative")
                                    .contains("GraalVM")
                                    .contains("gcc")
                                    .contains("zlib1g-dev");
                        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<os><family>unix</family></os>",
                "<jdk>[17,)</jdk>",
                "<property><name>env.CI</name></property>"
            })
    void aProfileTheMachineTurnsOnIsNotSaidToNeedTheCommand(String activation) throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        NATIVE_PROFILE.replace(
                                "<id>native</id>",
                                "<id>native</id><activation>" + activation + "</activation>")));

        Detection detection = detect();

        assertThat(detection.unplaced())
                .as("the build may turn it on by itself, so no -P is needed")
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .as("what the profile depends on, and what it needs")
                                        .doesNotContain("-Pnative")
                                        .doesNotContain("is off")
                                        .contains("active only under a condition on")
                                        .contains("GraalVM"));
    }

    private static int lineOf(String xml) {
        List<String> lines = xml.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("<plugin>")) {
                return i + 1;
            }
        }
        throw new AssertionError("no plugin");
    }

    @Test
    void aProfileTheCheckoutTurnsOnIsAnsweredAndNotNamed() throws IOException {
        f.pom("pom.xml", project("child", NATIVE_PROFILE)).pom(".mvn/maven.config", "-Pnative\n");

        Detection detection = detect();

        assertThat(only("graalvm.version").line())
                .as("the build runs it, so its tools are answered")
                .isPositive();
        assertThat(detection.unplaced())
                .as("nothing is left out")
                .noneMatch(u -> u.note().contains("profile native"));
    }

    @Test
    void aScriptAProfileLeftOffRunsIsNamed() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <profiles><profile>
                            <id>dist</id>
                            <build><plugins><plugin>
                              <groupId>org.codehaus.mojo</groupId>
                              <artifactId>exec-maven-plugin</artifactId>
                              <executions><execution><id>tree</id><configuration>
                                <executable>${project.basedir}/tools/build-tree.sh</executable>
                              </configuration></execution>
                              <execution><id>java</id><configuration>
                                <executable>${java.home}/bin/java</executable>
                              </configuration></execution></executions>
                            </plugin></plugins></build>
                          </profile></profiles>
                        """));

        assertThat(detect().unplaced())
                .as("what the script needs is the person's to add, and the JDK's java is not")
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .as("the profile and what it runs")
                                        .contains("profile dist")
                                        .contains("build-tree.sh")
                                        .doesNotContain("bin/java"));
    }

    /**
     * Harm prevented: a native build turned on by the checkout gets the newest GraalVM instead of
     * the one its profile pins.
     */
    @Test
    void aNativeProfileTheCheckoutTurnsOnKeepsTheGraalvmItPins() throws IOException {
        String graal =
                "https://github.com/graalvm/graalvm-ce-builds/releases/download/graal-25.6.5.1/"
                        + "graalvm-community-jdk-25i6-25.0.5.1_linux-x64_bin.tar.gz";
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                """
                                  <profiles><profile>
                                    <id>native</id>
                                    <properties>
                                      <g.url>%s</g.url>
                                      <g.sha256>%s</g.sha256>
                                    </properties>
                                    <build><plugins><plugin>
                                      <groupId>org.graalvm.buildtools</groupId>
                                      <artifactId>native-maven-plugin</artifactId>
                                    </plugin></plugins></build>
                                  </profile></profiles>
                                """
                                        .formatted(graal, "c".repeat(64))))
                .pom(".mvn/maven.config", "-Pnative\n");

        Detection detection = detect();

        assertThat(only("jdk.pin.g").value())
                .as("the profile's pin, which resolve takes over the newest GraalVM")
                .isEqualTo(graal + " " + "c".repeat(64));
        assertThat(only("graalvm.version").line()).as("the native build is answered").isPositive();
        assertThat(detection.unplaced()).as("nothing is left out").isEmpty();
    }

    private static String script(String id, String activation, String executable) {
        return """
                  <profile>
                    <id>%s</id>%s
                    <build><plugins><plugin>
                      <groupId>org.codehaus.mojo</groupId>
                      <artifactId>exec-maven-plugin</artifactId>
                      <configuration><executable>%s</executable></configuration>
                    </plugin></plugins></build>
                  </profile>
                """
                .formatted(id, activation, executable);
    }

    private static String profiles(String... profiles) {
        return "  <profiles>\n" + String.join("", profiles) + "  </profiles>\n";
    }

    @Test
    void aProfileAParentInTheLocalRepositoryLeavesOffIsNamed() throws IOException {
        String xml =
                project(
                        "above",
                        NATIVE_PROFILE.replace(
                                "</profiles>",
                                script("dist", "", "${project.basedir}/build-tree.sh")
                                        + "</profiles>"));
        f.localPom("org.example", "above", "1", xml)
                .pom("pom.xml", project("child", parent("above", "")));

        List<Unplaced> unplaced = detect().unplaced();

        assertThat(unplaced).as("each profile once").hasSize(2);
        assertThat(unplaced)
                .as("the parent's own file, on the person's machine")
                .allSatisfy(
                        u ->
                                assertThat(u.file())
                                        .contains(".m2/repository")
                                        .endsWith("above-1.pom"));
        assertThat(unplaced.get(0).line()).as("the plugin's line there").isEqualTo(lineOf(xml));
        assertThat(unplaced.get(0).note())
                .as("which profile, how it is turned on, what it needs")
                .contains("profile native")
                .contains("-Pnative")
                .contains("GraalVM")
                .contains("gcc")
                .contains("zlib1g-dev");
        assertThat(unplaced.get(1).note())
                .as("the profile and what it runs")
                .contains("profile dist")
                .contains("-Pdist")
                .contains("build-tree.sh");
    }

    @Test
    void aProfileOfACheckoutParentNoModuleListReachesIsNamedOnce() throws IOException {
        f.pom("build/pom.xml", project("above", NATIVE_PROFILE))
                .pom(
                        "pom.xml",
                        project(
                                "child",
                                parent("above", "build/pom.xml")
                                        + "<modules><module>one</module></modules>"))
                .pom("one/pom.xml", project("one", parent("above", "../build/pom.xml")));

        assertThat(detect().unplaced())
                .as("two poms with one parent give one note, in the parent's file")
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.file()).isEqualTo("build/pom.xml");
                            assertThat(u.note()).contains("profile native");
                        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"activeByDefault", "-Pnative", "-Dgo"})
    void aParentsProfileTheBuildRunsIsAnsweredAndNotNamed(String how) throws IOException {
        String activation =
                switch (how) {
                    case "activeByDefault" ->
                            "<activation><activeByDefault>true</activeByDefault></activation>";
                    case "-Dgo" -> "<activation><property><name>go</name></property></activation>";
                    default -> "";
                };
        f.localPom(
                        "org.example",
                        "above",
                        "1",
                        project(
                                "above",
                                NATIVE_PROFILE.replace(
                                        "<id>native</id>", "<id>native</id>" + activation)))
                .pom("pom.xml", project("child", parent("above", "")));
        if (how.startsWith("-")) {
            f.pom(".mvn/maven.config", how + "\n");
        }

        Detection detection = detect();

        assertThat(detection.findings())
                .as("its tools are answered")
                .extracting(Finding::key)
                .contains("graalvm.version");
        assertThat(detection.unplaced())
                .as("nothing is left out")
                .noneMatch(u -> u.note().contains("profile native"));
    }

    @Test
    void aParentsProfileTheMachineTurnsOnIsNotSaidToNeedTheCommand() throws IOException {
        f.localPom(
                        "org.example",
                        "above",
                        "1",
                        project(
                                "above",
                                NATIVE_PROFILE.replace(
                                        "<id>native</id>",
                                        "<id>native</id><activation><os><family>unix</family></os>"
                                                + "</activation>")))
                .pom("pom.xml", project("child", parent("above", "")));

        assertThat(detect().unplaced())
                .as("the build may turn it on by itself")
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .contains("active only under a condition on")
                                        .doesNotContain("-Pnative"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "${tool}",
                "${project.basedir}/x",
                "${project.build.directory}/x",
                "${project.artifactId}-${project.version}"
            })
    void whatTheBuildRunsAlreadyIsNotNamedAgainForAParentsProfile(String executable)
            throws IOException {
        String runs =
                """
                  <build><plugins><plugin>
                    <groupId>org.codehaus.mojo</groupId>
                    <artifactId>exec-maven-plugin</artifactId>
                    <configuration><executable>EXECUTABLE</executable></configuration>
                  </plugin></plugins></build>
                """
                        .replace("EXECUTABLE", executable);
        f.localPom(
                        "org.example",
                        "above",
                        "1",
                        project(
                                "above",
                                "<properties><tool>make</tool></properties>"
                                        + runs
                                        + profiles(
                                                script("same", "", executable),
                                                script("other", "", "${nowhere}/x${tool}"))))
                .pom("pom.xml", project("child", parent("above", "")));

        assertThat(detect().unplaced())
                .filteredOn(u -> u.note().contains("profile "))
                .as("only the program the build does not run, filled in as far as it can be")
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .contains("profile other")
                                        .contains("runs xmake,"));
    }
}
