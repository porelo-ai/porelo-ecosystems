package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.properties;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a task is refused a host its build reaches, or a credential is copied. */
class RulesTest extends DetectionCase {
    @Test
    void aHostAndAKnownCredentialHaveKeysOfTheirOwn() throws IOException {
        f.pom("pom.xml", project("child", repository("corp", "https://nexus.example.org/m")))
                .settings(
                        """
                        <settings><servers><server>
                          <id>corp</id><password>hunter2</password>
                        </server></servers></settings>
                        """);

        Finding host = only("host.nexus.example.org");
        Finding credential = only("credential.corp");

        assertThat(host.value()).isEqualTo("nexus.example.org");
        assertThat(host.origin()).isEqualTo(Finding.Origin.CHECKOUT);
        assertThat(credential.value()).as("by its id").isEqualTo("corp");
        assertThat(credential.origin()).isEqualTo(Finding.Origin.YOURS);
        assertThat(credential.file()).isEqualTo(".m2/settings.xml");
        assertThat(detect().asMap().toString()).as("its value nowhere").doesNotContain("hunter2");
    }

    /** Harm prevented: a secret's value, or a hint at it, reaches the answer. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<username>s3cr3t-user</username><password>s3cr3t-plain</password>",
                "<username>u</username><password>${env.S3CR3T_TOKEN}</password>",
                "<username>u</username><password>{s3cr3tMaven3=}</password>",
                "<username>u</username><password>{[name=master,version=4.0]s3cr3tMaven4=}"
                        + "</password>",
                "<configuration><httpHeaders><property><name>S3cr3t-Token</name>"
                        + "<value>s3cr3t-header</value></property></httpHeaders>"
                        + "</configuration>",
                "<privateKey>/keys/s3cr3t-key</privateKey><passphrase>s3cr3t-pass</passphrase>",
                "<username>s3cr3t-user</username><password>s3cr3t-plain</password>"
                        + "<privateKey>/keys/s3cr3t-key</privateKey>"
                        + "<passphrase>s3cr3t-pass</passphrase>",
                "<username>u</username><password>s3cr3t-plain</password>"
                        + "<configuration><httpHeaders><property><name>X-Custom</name>"
                        + "<value>s3cr3t-header</value></property></httpHeaders>"
                        + "</configuration>"
            })
    void aCredentialIsNamedByItsIdAloneWhateverItSends(String server) throws IOException {
        f.pom("pom.xml", project("child", repository("corp", "https://nexus.example.org/m")))
                .settings(
                        "<settings><servers><server><id>corp</id>"
                                + server
                                + "</server></servers></settings>");

        assertThat(only("credential.corp").value()).as("by its id").isEqualTo("corp");
        assertThat(detect().asMap().toString())
                .as("no secret's value, encrypted or not, no login, no header's name")
                .doesNotContainIgnoringCase("s3cr3t");
    }

    /**
     * Harm prevented: a task's settings send a repository the person's mirror takes past that
     * mirror, where the egress refuses it.
     */
    @Test
    void aMirrorIsARepositoryWithWhatItTakesAsTheExtension() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .settings(
                        """
                        <settings><mirrors><mirror>
                          <id>inhouse</id>
                          <url>https://repo.example.org/maven</url>
                          <mirrorOf>external:*,!local</mirrorOf>
                        </mirror></mirrors></settings>
                        """);

        Finding repository = only("repository.inhouse");
        Finding takes = only("extension.mirrorOf.inhouse");

        assertThat(repository.value()).as("its URL").isEqualTo("https://repo.example.org/maven");
        assertThat(takes.value()).as("as written").isEqualTo("external:*,!local");
        assertThat(List.of(takes.file(), takes.line()))
                .as("at the mirror")
                .isEqualTo(List.of(repository.file(), repository.line()));
    }

    @Test
    void aRepositoryOfAPomIsARepositoryTakingOnlyItself() throws IOException {
        f.pom("pom.xml", project("child", repository("corp", "https://nexus.example.org/m")));

        assertThat(only("repository.corp").value()).isEqualTo("https://nexus.example.org/m");
        assertThat(detect().findings())
                .as("it stands for itself alone")
                .noneMatch(x -> x.key().startsWith("extension."));
    }

    /** Harm prevented: a proxy of the same id hides the mirror, and the task goes around it. */
    @Test
    void aProxyUnderTheMirrorsIdDoesNotHideTheMirror() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .settings(
                        """
                        <settings>
                          <proxies><proxy><id>inhouse</id><host>proxy.example.org</host>
                            <port>3128</port></proxy></proxies>
                          <mirrors><mirror><id>inhouse</id><mirrorOf>*</mirrorOf>
                            <url>https://repo.example.org/maven</url></mirror></mirrors>
                        </settings>
                        """);

        assertThat(only("repository.inhouse").value()).isEqualTo("https://repo.example.org/maven");
        assertThat(only("extension.mirrorOf.inhouse").value()).isEqualTo("*");
    }

    /** Harm prevented: one of two addresses under one name is dropped without a word. */
    @Test
    void twoAddressesUnderOneIdAreUnknownAndNeitherIsSent() throws IOException {
        f.pom(
                        "pom.xml",
                        project("child", "<modules><module>a</module><module>b</module></modules>"))
                .pom("a/pom.xml", project("a", repository("corp", "https://one.example.org/m")))
                .pom("b/pom.xml", project("b", repository("corp", "https://two.example.org/m")));

        assertThat(detect().findings())
                .noneMatch(x -> x.key().equals("repository.corp"))
                .anyMatch(x -> x.unknown() && x.key().equals("unknown.repository.corp"));
    }

    /** Harm prevented: the task's Maven picks another of two mirrors than the person's does. */
    @Test
    void mirrorsAreAnsweredInTheOrderOfTheSettings() throws IOException {
        f.pom("pom.xml", project("child", repository("corp", "https://corp.example.org/m")))
                .settings(
                        """
                        <settings><mirrors>
                          <mirror><id>first</id><mirrorOf>central,other</mirrorOf>
                            <url>https://first.example.org/m</url></mirror>
                          <mirror><id>second</id><mirrorOf>*</mirrorOf>
                            <url>https://second.example.org/m</url></mirror>
                        </mirrors></settings>
                        """);

        List<String> keys = detect().findings().stream().map(Finding::key).toList();

        assertThat(keys.indexOf("extension.mirrorOf.first"))
                .as("Maven tries patterns in the order the settings write them")
                .isNotNegative()
                .isLessThan(keys.indexOf("extension.mirrorOf.second"));
    }

    /** Harm prevented: a mirror of some layouts only takes every repository in the task. */
    @Test
    void aMirrorOfSomeLayoutsOnlyIsUnknown() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                "<repositories><repository><id>p</id>"
                                        + "<url>https://p2.example.org/r</url><layout>p2</layout>"
                                        + "</repository></repositories>"))
                .settings(
                        """
                        <settings><mirrors><mirror><id>m</id><mirrorOf>*</mirrorOf>
                          <mirrorOfLayouts>p2</mirrorOfLayouts>
                          <url>https://mirror.example.org/m</url></mirror></mirrors></settings>
                        """);

        assertThat(detect().findings())
                .noneMatch(x -> x.key().equals("extension.mirrorOf.m"))
                .anyMatch(x -> x.unknown() && x.key().equals("unknown.mirrorOf.m"));
    }

    /** Harm prevented: a name or pattern Porelo cannot carry is sent and split or refused. */
    @ParameterizedTest
    @CsvSource({"in.house, *", "inhouse, '*,a;b'", "inhouse, '*, b'"})
    void whatPoreloCannotCarryIsUnknownAndNeverSent(String id, String mirrorOf) throws IOException {
        f.pom("pom.xml", project("child", ""))
                .settings(
                        """
                        <settings><mirrors><mirror>
                          <id>%s</id><url>https://repo.example.org/m</url>
                          <mirrorOf>%s</mirrorOf>
                        </mirror></mirrors></settings>
                        """
                                .formatted(id, mirrorOf));

        assertThat(detect().findings())
                .as("nothing goes into the draft for it")
                .noneMatch(x -> x.key().startsWith("extension."))
                .noneMatch(x -> x.key().equals("repository.in.house"))
                .anyMatch(x -> x.unknown() && x.key().contains(id));
    }

    @Test
    void aRepositoryWithoutAServerNamesNoCredential() throws IOException {
        f.pom("pom.xml", project("child", repository("open", "https://open.example.org/m")));

        assertThat(detect().findings())
                .as("the person is not sent to store what does not exist")
                .noneMatch(x -> x.key().startsWith("credential."));
    }

    @Test
    void builtInCentralStandsAsTheMachinesWithNoFile() throws IOException {
        f.pom("pom.xml", project("child", ""));

        Finding central =
                detect().findings().stream()
                        .filter(x -> x.key().equals("host.repo.maven.apache.org"))
                        .findFirst()
                        .orElseThrow();

        assertThat(central.origin()).isEqualTo(Finding.Origin.MACHINE);
        assertThat(central.file()).as("the contract's way of saying no file").isEmpty();
        assertThat(central.line()).as("no file, so no line").isZero();
        assertThat(central.note())
                .as("nobody moved it, so it is Maven's own")
                .contains("Maven's built-in");
    }

    /**
     * Harm prevented: a host the checkout chose passes for Maven's own Central, and the person lets
     * it in without reading it.
     */
    @Test
    void aCentralTheCheckoutMovedElsewhereIsNotCalledMavensBuiltIn() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<properties><maven.repo.central>https://corp.example.org/m2"
                                + "</maven.repo.central></properties>"));

        List<Finding> moved =
                detect().findings().stream()
                        .filter(x -> x.key().equals("host.corp.example.org"))
                        .toList();

        assertThat(moved)
                .as("the moved Central, as a repository and a plugin repository")
                .hasSize(2)
                .allSatisfy(
                        x ->
                                assertThat(x.note())
                                        .as("not Maven's default")
                                        .doesNotContain("built-in"));
        assertThat(moved)
                .as("the pom that moved it, at the property's line")
                .extracting(Finding::file, Finding::line, Finding::origin)
                .containsOnly(tuple("pom.xml", 7, Finding.Origin.CHECKOUT));
    }

    /**
     * Harm prevented: a host the checkout or the person chose is shown without the file that chose
     * it. The sources and their order are the ones real Maven was seen to take: what Maven is
     * given, then the person's active settings profile over the pom, then the JVM's.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "maven.config alone,         0, 1, 0, 0, config.example.org,   .mvn/maven.config, 1, CHECKOUT",
        "a settings profile alone,   0, 0, 1, 0, settings.example.org, .m2/settings.xml,  6, YOURS",
        "jvm.config alone,           0, 0, 0, 1, jvm.example.org,      .mvn/jvm.config,   1, CHECKOUT",
        "maven.config over the pom,  1, 1, 0, 0, config.example.org,   .mvn/maven.config, 1, CHECKOUT",
        "the settings over the pom,  1, 0, 1, 0, settings.example.org, .m2/settings.xml,  6, YOURS",
        "the pom over jvm.config,    1, 0, 0, 1, pom.example.org,      pom.xml,           7, CHECKOUT",
        "maven.config over all,      1, 1, 1, 1, config.example.org,   .mvn/maven.config, 1, CHECKOUT"
    })
    void aMovedCentralNamesTheFileWhoseValueMavenTakes(
            String name,
            int inPom,
            int inMavenConfig,
            int inSettings,
            int inJvmConfig,
            String host,
            String file,
            int line,
            Finding.Origin origin)
            throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        inPom == 1
                                ? properties("maven.repo.central", "https://pom.example.org/m")
                                : ""));
        if (inMavenConfig == 1) {
            f.pom(".mvn/maven.config", "-Dmaven.repo.central=https://config.example.org/m\n");
        }
        if (inJvmConfig == 1) {
            f.pom(".mvn/jvm.config", "-Xmx1g -Dmaven.repo.central=https://jvm.example.org/m\n");
        }
        if (inSettings == 1) {
            f.settings(
                    """
                    <settings>
                      <profiles>
                        <profile>
                          <id>corp</id>
                          <properties>
                            <maven.repo.central>https://settings.example.org/m</maven.repo.central>
                          </properties>
                        </profile>
                      </profiles>
                      <activeProfiles><activeProfile>corp</activeProfile></activeProfiles>
                    </settings>
                    """);
        }

        List<Finding> moved =
                detect().findings().stream().filter(x -> x.key().equals("host." + host)).toList();

        assertThat(moved)
                .as("%s: the repository and the plugin repository, where the value is set", name)
                .extracting(Finding::file, Finding::line, Finding::origin)
                .containsExactly(tuple(file, line, origin), tuple(file, line, origin));
    }

    @Test
    void whatIsUnknownCrossesTheContractWithItsPlace() throws IOException {
        f.pom("pom.xml", project("child", repository("r", "https://${nope}/m")));

        Finding unknown = only("unknown.${nope}");

        assertThat(unknown.unknown()).isTrue();
        assertThat(unknown.value()).as("the contract refuses a value here").isEmpty();
        assertThat(unknown.file()).isEqualTo("pom.xml");
    }

    @Test
    void anExtensionIsAnUnplacedFindingNamingItsFile() throws IOException {
        f.pom("pom.xml", project("child", "")).pom(".mvn/extensions.xml", "<extensions/>");

        assertThat(detect().unplaced())
                .as("its code is never loaded, so the answer says what it leaves out")
                .anyMatch(u -> u.file().equals(".mvn/extensions.xml"));
    }

    /** Harm prevented: a person is told of a gap and not how to close it themselves. */
    @ParameterizedTest
    @CsvSource({
        ".mvn/extensions.xml, <extensions/>",
        ".mvn/maven.config, -f",
        ".mvn/jvm.config, -javaagent:agent.jar"
    })
    void whatTheAnswerLeavesOutSaysWhereToWriteItInTheFile(String file, String content)
            throws IOException {
        f.pom("pom.xml", project("child", "")).pom(file, content + "\n");

        assertThat(detect().unplaced())
                .as("the keys a draft itself writes, each with an example")
                .filteredOn(u -> u.file().equals(file))
                .isNotEmpty()
                .allSatisfy(
                        u ->
                                assertThat(u.note())
                                        .as("the host's key, and the tool's")
                                        .contains("egress.domains")
                                        .contains("domains: [\"repo.example.org\"]")
                                        .contains("image.run")
                                        .contains("RUN apt-get update")
                                        .as("in the file Porelo writes")
                                        .contains("add it in porelo.yml")
                                        .doesNotContain("project.yml"));
    }

    /** Harm prevented: a build stops on a host its plugin names in plain sight. */
    @Test
    void aJavadocLinkIsAHostAtItsLine() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.apache.maven.plugins",
                                "maven-javadoc-plugin",
                                """
                                <configuration><links>
                                  <link>https://docs.example.org/api/</link>
                                </links></configuration>
                                """)));

        Finding host = only("host.docs.example.org");

        assertThat(host.file()).as("where it stands").isEqualTo("pom.xml");
        assertThat(host.line()).as("the link's own line").isEqualTo(10);
        assertThat(host.note()).as("what asks it").contains("maven-javadoc-plugin");
    }

    @Test
    void aJavadocLinkInAnExecutionIsAHostToo() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.apache.maven.plugins",
                                "maven-javadoc-plugin",
                                """
                                <executions><execution><id>a</id>
                                  <configuration><links>
                                    <link>https://docs.example.org/api/</link>
                                  </links></configuration>
                                </execution></executions>
                                """)));

        assertThat(only("host.docs.example.org").value())
                .as("mapstruct's stands so")
                .isEqualTo("docs.example.org");
    }

    @Test
    void aJavadocLinkManagedForAPluginTheBuildRunsIsAHost() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                        <build>
                          <pluginManagement><plugins><plugin>
                            <artifactId>maven-javadoc-plugin</artifactId>
                            <configuration><links>
                              <link>https://docs.example.org/api/</link>
                            </links></configuration>
                          </plugin></plugins></pluginManagement>
                          <plugins><plugin>
                            <artifactId>maven-javadoc-plugin</artifactId>
                          </plugin></plugins>
                        </build>
                        """));

        assertThat(only("host.docs.example.org").value())
                .as("the build runs it with what is managed")
                .isEqualTo("docs.example.org");
    }

    @Test
    void aLinkInAProfileTheMachineDecidesOpensNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                        <profiles><profile><id>win</id>
                          <activation><os><family>windows</family></os></activation>
                          <build><plugins><plugin>
                            <artifactId>maven-javadoc-plugin</artifactId>
                            <configuration><links>
                              <link>https://docs.example.org/api/</link>
                            </links></configuration>
                          </plugin></plugins></build>
                        </profile></profiles>
                        """));

        assertThat(detect().findings())
                .as("what such a profile holds is not answered, and opens no host")
                .noneMatch(x -> x.key().equals("host.docs.example.org"));
    }

    @ParameterizedTest
    @CsvSource({"../other/target/site/apidocs", "/opt/javadoc/api", "file:///opt/javadoc/api"})
    void aLocalLinkNeedsNoHostAndIsNoUnknown(String link) throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.apache.maven.plugins",
                                "maven-javadoc-plugin",
                                "<configuration><links><link>"
                                        + link
                                        + "</link></links></configuration>")));

        assertThat(detect().findings())
                .as("javadoc reads it from disk")
                .noneMatch(x -> x.key().startsWith("unknown."));
    }

    @Test
    void aPluginsHostNamesNoCredential() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                plugin(
                                        "org.apache.maven.plugins",
                                        "maven-javadoc-plugin",
                                        "<configuration><links>"
                                                + "<link>https://docs.example.org/</link>"
                                                + "</links></configuration>")))
                .settings(
                        """
                        <settings><servers><server>
                          <id>maven-javadoc-plugin</id><username>u</username>
                        </server></servers></settings>
                        """);

        assertThat(detect().findings())
                .as("no plugin looks a server up by its own name")
                .noneMatch(x -> x.key().startsWith("credential."));
        assertThat(only("host.docs.example.org").note())
                .as("nor is one missing")
                .doesNotContain("credential");
    }

    @Test
    void aJavadocPluginOnlyManagedOpensNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                        <build><pluginManagement><plugins><plugin>
                          <artifactId>maven-javadoc-plugin</artifactId>
                          <configuration><links>
                            <link>https://docs.example.org/api/</link>
                          </links></configuration>
                        </plugin></plugins></pluginManagement></build>
                        """));

        assertThat(detect().findings())
                .as("no build runs it")
                .noneMatch(x -> x.key().equals("host.docs.example.org"));
    }

    @Test
    void aJavadocLinkThatNamesNoHostIsSaid() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.apache.maven.plugins",
                                "maven-javadoc-plugin",
                                "<configuration><links><link>${not.set}/api/</link></links>"
                                        + "</configuration>")));

        assertThat(detect().findings())
                .as("unknown, rather than left out")
                .anyMatch(
                        x ->
                                x.unknown()
                                        && x.key().contains("not.set")
                                        && x.note().contains("maven-javadoc-plugin"));
    }

    /** Harm prevented: a build stops on the key servers its signature check asks by default. */
    @Test
    void pgpverifysDefaultKeyServersAreHostsAtThePlugin() throws IOException {
        f.pom(
                "pom.xml",
                project("child", plugin("org.simplify4u.plugins", "pgpverify-maven-plugin", "")));

        for (String name :
                new String[] {"keyserver.ubuntu.com", "keys.openpgp.org", "pgp.mit.edu"}) {
            Finding host = only("host." + name);
            assertThat(host.line()).as("the plugin's line").isEqualTo(7);
            assertThat(host.note()).as("what asks it").contains("pgpverify-maven-plugin");
        }
    }

    @Test
    void aBlankKeyServerLeavesTheDefaults() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.simplify4u.plugins",
                                "pgpverify-maven-plugin",
                                "<configuration><pgpKeyServer>  </pgpKeyServer></configuration>")));

        assertThat(only("host.keys.openpgp.org").value())
                .as("a blank says nothing, so the plugin takes its own")
                .isEqualTo("keys.openpgp.org");
    }

    @Test
    void pgpverifysOwnKeyServerReplacesTheDefaults() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.simplify4u.plugins",
                                "pgpverify-maven-plugin",
                                "<configuration><pgpKeyServer>hkps://keys.example.org,"
                                        + " hkps://more.example.org</pgpKeyServer>"
                                        + "</configuration>")));

        assertThat(detect().findings())
                .as("only what it says")
                .anyMatch(x -> x.key().equals("host.keys.example.org"))
                .anyMatch(x -> x.key().equals("host.more.example.org"))
                .noneMatch(x -> x.key().equals("host.keys.openpgp.org"));
    }

    /** Harm prevented: a plugin's extension leaves the same gap with no way to close it. */
    @Test
    void aPomsExtensionSaysWhereToWriteItInTheFile() throws IOException {
        f.pom(
                "pom.xml",
                project("child", plugin("org.example", "p", "<extensions>true</extensions>")));

        assertThat(detect().unplaced())
                .as("the same gap, from a plugin")
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .as("the host's key, and the tool's")
                                        .contains("egress.domains")
                                        .contains("image.run")
                                        .as("in the file Porelo writes")
                                        .contains("add it in porelo.yml"));
    }

    /** Harm prevented: a person trusts a path that does not exist in the task. */
    @Test
    void aLocalRepositoryNeedsNoHostAndItsPathInTheTask() throws IOException {
        f.pom("pom.xml", project("child", repository("r", "file:///srv/repo")));

        assertThat(detect().unplaced())
                .as("no host is missing, but the path may be")
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .as("what is true of each")
                                        .contains("needs no host")
                                        .contains("must exist in the task")
                                        .doesNotContain("needs nothing"));
    }

    /** Harm prevented: a person edits the project file for what only the file's mode fixes. */
    @Test
    void aFileThatCannotBeReadPromisesNoKey() throws IOException {
        f.pom("pom.xml", project("child", "")).pom(".mvn/maven.config", "-X\n");
        java.nio.file.Path config = f.checkout.resolve(".mvn/maven.config");
        java.nio.file.Files.setPosixFilePermissions(config, java.util.Set.of());

        assertThat(detect().unplaced())
                .as("the build stops on it too")
                .filteredOn(u -> u.file().equals(".mvn/maven.config"))
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .as("nothing to write")
                                        .contains("nothing in porelo.yml changes that")
                                        .doesNotContain("egress.domains"));
    }

    /** Harm prevented: the wrapper's Maven and host go unsaid, and so does how to add them. */
    @Test
    void aWrapperFileTooLargeSaysWhereToWriteWhatItNeeds() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(".mvn/wrapper/maven-wrapper.properties", "a=b\n".repeat(300_000));

        assertThat(detect().unplaced())
                .as("what stands in it is not read")
                .filteredOn(u -> u.file().equals(".mvn/wrapper/maven-wrapper.properties"))
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .contains("egress.domains")
                                        .as("in the file Porelo writes")
                                        .contains("add it in porelo.yml"));
    }

    /** Harm prevented: what a file too large to read asks is unknown, and unsaid how to add. */
    @Test
    void aFileTooLargeSaysWhereToWriteWhatItNeeds() throws IOException {
        f.pom("pom.xml", project("child", "")).pom(".mvn/maven.config", "-X\n".repeat(600_000));

        assertThat(detect().unplaced())
                .as("what stands in it is not read")
                .filteredOn(u -> u.file().equals(".mvn/maven.config"))
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .as("the host's key")
                                        .contains("too large")
                                        .contains("egress.domains")
                                        .as("in the file Porelo writes")
                                        .contains("add it in porelo.yml"));
    }

    @Test
    void aWholeAnswerCrossesTheWireUnchanged() throws IOException {
        f.pom("pom.xml", project("child", repository("r", "https://r.example.org/")))
                .pom(".mvn/extensions.xml", "<extensions/>");

        Detection answer = detect();

        assertThat(Detection.of(answer.asMap()))
                .as("nothing the contract would refuse on the other side")
                .isEqualTo(answer);
    }
}
