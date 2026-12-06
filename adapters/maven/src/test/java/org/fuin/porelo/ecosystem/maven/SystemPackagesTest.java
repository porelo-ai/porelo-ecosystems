package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.util.List;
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
                .as("neither its own script nor the JDK's java needs a package")
                .containsExactlyInAnyOrder(
                        "package.protoc",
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
}
