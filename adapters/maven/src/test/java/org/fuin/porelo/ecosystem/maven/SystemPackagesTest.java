package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;

/** Harm prevented: the build fails in its box on a program the image lacks. */
class SystemPackagesTest extends DetectionCase {
    @Test
    void aPluginThatRunsAProgramNamesItsPackage() throws IOException {
        f.pom(
                "pom.xml",
                project("child", plugin("org.graalvm.buildtools", "native-maven-plugin", "")));

        assertThat(only("package.gcc").value()).isEqualTo("gcc");
        assertThat(only("package.libc6-dev").value())
                .as("native-image links against it")
                .isEqualTo("libc6-dev");
        assertThat(only("graalvm.version").line())
                .as("Resolve fetches GraalVM for this, naming the plugin")
                .isPositive();
        assertThat(only("package.zlib1g-dev").line()).as("the plugin's line").isPositive();
    }

    @Test
    void aNativeBuildInTwoModulesStandsWhereItsPackagesDo() throws IOException {
        String plugin = plugin("org.graalvm.buildtools", "native-maven-plugin", "");
        f.pom("pom.xml", project("root", "<modules><module>a</module><module>b</module></modules>"))
                .pom("a/pom.xml", project("a", plugin))
                .pom("b/pom.xml", project("b", plugin));

        assertThat(only("graalvm.version").file())
                .as("one tool, one place, as its packages")
                .isEqualTo(only("package.gcc").file());
    }

    @Test
    void aPluginOnlyManagedNeedsNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <build><pluginManagement><plugins><plugin>
                            <groupId>org.graalvm.buildtools</groupId>
                            <artifactId>native-maven-plugin</artifactId>
                          </plugin></plugins></pluginManagement></build>
                        """));

        assertThat(detect().findings())
                .as("no build runs it")
                .noneMatch(x -> x.key().equals("package.gcc"));
    }

    @Test
    void whatExecRunsIsNamedAndOwnScriptsAreNot() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.codehaus.mojo",
                                "exec-maven-plugin",
                                """
                                <executions>
                                  <execution><id>a</id><configuration><executable>/usr/bin/protoc</executable></configuration></execution>
                                  <execution><id>b</id><configuration><executable>./gen.sh</executable></configuration></execution>
                                  <execution><id>d</id><configuration><executable>${java.home}/bin/java</executable></configuration></execution>
                                  <execution><id>c</id><configuration><executable>${tool.path}</executable></configuration></execution>
                                </executions>
                                """)));

        List<Finding> packages =
                detect().findings().stream().filter(x -> x.key().startsWith("package.")).toList();

        assertThat(packages)
                .extracting(Finding::key)
                .as(
                        "protoc under the package that holds it; neither its own script nor the JDK's java needs a package")
                .containsExactlyInAnyOrder(
                        "package.protobuf-compiler",
                        "package.${tool.path}",
                        "package.default-jdk-headless",
                        "package.maven");
        assertThat(only("package.${tool.path}").unknown()).as("never guessed").isTrue();
    }

    @Test
    void theCodehausRpmPluginNeedsRpmbuildFromTheRpmPackage() throws IOException {
        f.pom("pom.xml", project("child", plugin("org.codehaus.mojo", "rpm-maven-plugin", "")));

        assertThat(only("package.rpm").value())
                .as("rpm-maven-plugin runs rpmbuild, which Ubuntu's rpm package holds")
                .isEqualTo("rpm");
        assertThat(only("package.rpm").line())
                .as("the plugin's line, so the person reads why")
                .isPositive();
    }

    @Test
    void aScriptOfTheCheckoutNamedByItsFullPathNeedsNoPackage() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.codehaus.mojo",
                                "exec-maven-plugin",
                                "<configuration><executable>${project.basedir}/tools/gen.sh"
                                        + "</executable></configuration>")));

        assertThat(detect().findings())
                .as("no distribution packages the checkout's own script")
                .noneMatch(x -> x.key().equals("package.gen.sh"));
    }

    /**
     * Harm prevented: the image tries to install a package named after a program, which no
     * distribution holds, and the task never builds.
     */
    @Test
    void aProgramNoPackageIsKnownToHoldIsNamedUnplacedAtItsLine() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.codehaus.mojo",
                                "exec-maven-plugin",
                                """
                                <executions>
                                  <execution><id>a</id><configuration><executable>flutter</executable></configuration></execution>
                                  <execution><id>b</id><configuration><executable>/opt/dart/bin/dart</executable></configuration></execution>
                                  <execution><id>g</id><configuration><executable>git</executable></configuration></execution>
                                </executions>
                                """)));

        Detection detection = detect();

        assertThat(detection.findings())
                .as("no package is guessed from a program's name")
                .noneMatch(
                        x -> x.key().equals("package.flutter") || x.key().equals("package.dart"));
        assertThat(detection.findings())
                .as("a program known by its bare name stays its package")
                .anyMatch(x -> x.key().equals("package.git"));
        assertThat(detection.unplaced())
                .as("each program named at its executable's line, in the order read")
                .filteredOn(u -> u.note().startsWith("exec-maven-plugin runs "))
                .extracting(u -> u.note().split(",")[0], u -> u.file(), u -> u.line() > 0)
                .containsExactly(
                        tuple("exec-maven-plugin runs flutter", "pom.xml", true),
                        tuple("exec-maven-plugin runs dart", "pom.xml", true));
    }
}
