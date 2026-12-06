package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import org.junit.jupiter.api.Test;

/** Harm prevented: a person is asked to open a host the build never reaches. */
class WhatTheBuildNeverReachesTest extends UnusualCheckoutCase {
    @Test
    void aRepositoryWithBothPoliciesOffIsNoHost() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <repositories><repository>
                            <id>r</id><url>https://off.example.org/m</url>
                            <releases><enabled>false</enabled></releases>
                            <snapshots><enabled>false</enabled></snapshots>
                          </repository></repositories>
                        """));

        assertThat(hosts(f.answer())).as("nothing asks it").doesNotContain("off.example.org");
    }

    @Test
    void aSettingsRepositoryWithBothPoliciesOffIsNoHost() throws IOException {
        f.settings(
                        """
                        <settings><profiles><profile><id>p</id>
                          <activation><activeByDefault>true</activeByDefault></activation>
                          <repositories><repository>
                            <id>r</id><url>https://off.example.org/m</url>
                            <releases><enabled>false</enabled></releases>
                            <snapshots><enabled>false</enabled></snapshots>
                          </repository></repositories>
                        </profile></profiles></settings>
                        """)
                .pom("pom.xml", project("child", ""));

        assertThat(hosts(f.answer())).as("nothing asks it").doesNotContain("off.example.org");
    }

    @Test
    void aRepositoryWithOnePolicyOnIsAHost() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <repositories><repository>
                            <id>r</id><url>https://on.example.org/m</url>
                            <releases><enabled>false</enabled></releases>
                          </repository></repositories>
                        """));

        assertThat(hosts(f.answer())).as("snapshots still ask it").contains("on.example.org");
    }

    @Test
    void aBlockedMirrorIsNamedAndNoHost() throws IOException {
        f.settings(
                        """
                        <settings><mirrors><mirror>
                          <id>m</id><mirrorOf>*</mirrorOf><blocked>true</blocked>
                          <url>https://blocked.example.org/</url>
                        </mirror></mirrors></settings>
                        """)
                .pom("pom.xml", project("child", ""));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(hosts(answer)).as("it is never reached").doesNotContain("blocked.example.org");
        assertThat(answer.unknowns()).as("and said").anyMatch(u -> u.why().contains("blocks"));
    }
}
