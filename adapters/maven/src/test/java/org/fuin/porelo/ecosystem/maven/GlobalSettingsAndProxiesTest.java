package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;

/** Harm prevented: a build the real settings steer differently is answered without them. */
class GlobalSettingsAndProxiesTest extends DetectionCase {
    private static final String PROXY =
            """
            <settings><proxies><proxy>
              <id>office</id><host>proxy.example.org</host><port>3128</port>
              <username>me</username><password>hunter2</password>
            </proxy></proxies></settings>
            """;

    @Test
    void anActiveProxyIsAHostAndItsCredentialIsNamedOnly() throws IOException {
        f.pom("pom.xml", project("child", "")).settings(PROXY);

        Finding proxy = only("host.proxy.example.org");

        assertThat(proxy.note()).as("what it is").contains("proxy office");
        assertThat(proxy.origin()).isEqualTo(Finding.Origin.YOURS);
        assertThat(only("credential.office").value()).isEqualTo("office");
        assertThat(detect().toString())
                .as("neither the name nor the password travels")
                .doesNotContain("hunter2")
                .doesNotContain("<username>")
                .doesNotContain("\"me\"");
    }

    @Test
    void anInactiveProxyIsNoHost() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .settings(
                        PROXY.replace("<id>office</id>", "<id>office</id><active>false</active>"));

        assertThat(detect().findings())
                .as("Maven does not go through it")
                .noneMatch(x -> x.key().equals("host.proxy.example.org"));
    }

    @Test
    void aProxyFromTheMachineIsUnknown() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .settings(PROXY.replace("proxy.example.org", "${env.PROXY_HOST}"));

        assertThat(only("unknown.${env.PROXY_HOST}").file()).isEqualTo(".m2/settings.xml");
    }

    @Test
    void globalSettingsNamedInMavenConfigAreTheCheckouts() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(".mvn/maven.config", "-gs\nci/global.xml\n")
                .pom(
                        "ci/global.xml",
                        """
                        <settings><mirrors><mirror>
                          <id>m</id><mirrorOf>*</mirrorOf><url>https://global.example.org/</url>
                        </mirror></mirrors></settings>
                        """);

        Finding mirror = only("host.global.example.org");

        assertThat(mirror.file()).isEqualTo("ci/global.xml");
        assertThat(mirror.origin()).isEqualTo(Finding.Origin.CHECKOUT);
    }

    @Test
    void globalSettingsThatAreMissingAreNamed() throws IOException {
        f.pom("pom.xml", project("child", "")).pom(".mvn/maven.config", "-gs\nmissing.xml\n");

        assertThat(detect().unplaced())
                .as("Maven stops on them")
                .anyMatch(
                        u ->
                                u.failure()
                                        && u.note().startsWith("missing.xml: ")
                                        && u.note().contains("not there"));
    }

    @Test
    void theWrappersOwnInstallationIsReadAsTheMachines() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        ".mvn/wrapper/maven-wrapper.properties",
                        "distributionUrl = https\\://x.example.org/apache-maven-3.9.15-bin.zip\n");
        Path conf =
                f.home.resolve(
                        ".m2/wrapper/dists/apache-maven-3.9.15-bin/abc/apache-maven-3.9.15/conf");
        Files.createDirectories(conf);
        Files.writeString(
                conf.resolve("settings.xml"),
                """
                <settings><mirrors><mirror>
                  <id>m</id><mirrorOf>*</mirrorOf><url>https://installed.example.org/</url>
                </mirror></mirrors></settings>
                """);

        Finding mirror = only("host.installed.example.org");

        assertThat(mirror.origin())
                .as("in the home, but the person did not write it")
                .isEqualTo(Finding.Origin.MACHINE);
        assertThat(mirror.file()).startsWith(".m2/wrapper/dists/");
    }
}
