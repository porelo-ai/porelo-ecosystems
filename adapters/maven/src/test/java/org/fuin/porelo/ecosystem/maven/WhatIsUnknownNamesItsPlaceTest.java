package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.junit.jupiter.api.Test;

/** Harm prevented: the person is sent to the wrong file, or to none, for what is unknown. */
class WhatIsUnknownNamesItsPlaceTest extends UnusualCheckoutCase {
    @Test
    void aProfileWithoutAnIdNamesItsPom() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <profiles>
                            <profile>
                              <activation><jdk>21</jdk></activation>
                              <repositories>
                                <repository><id>r</id><url>https://jdk.example.org/m</url></repository>
                              </repositories>
                            </profile>
                          </profiles>
                        """));

        assertThat(f.answer().unknowns())
                .as("the checkout's, with its file and line")
                .anyMatch(
                        u ->
                                u.what().startsWith("profile")
                                        && u.place().file().equals("pom.xml")
                                        && u.place().line() > 0
                                        && u.place().origin() == Origin.CHECKOUT);
    }

    @Test
    void aRepositoryWithoutAUrlNamesItsPom() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "  <repositories><repository><id>r</id></repository></repositories>\n"));

        assertThat(f.answer().unknowns())
                .as("the checkout's, with its file and line")
                .anyMatch(
                        u ->
                                u.what().equals("repository r")
                                        && u.place().file().equals("pom.xml")
                                        && u.place().line() > 0
                                        && u.place().origin() == Origin.CHECKOUT);
    }

    @Test
    void aMissingModuleNamesItsLine() throws IOException {
        f.pom("pom.xml", project("child", "  <modules><module>gone</module></modules>\n"));

        assertThat(f.answer().unplaced())
                .as("the module's own line")
                .anyMatch(u -> u.note().startsWith("module gone: ") && u.place().line() > 0);
    }

    @Test
    void aPomThatCannotBeParsedDoesNotNameTheMachinesPath() throws IOException {
        f.pom("pom.xml", "<project><notClosed></project>");

        RepositoryHostsAnswer answer = f.answer();

        assertThat(answer.unplaced()).as("it is named").isNotEmpty();
        assertThat(answer.toString())
                .as("in the file's own terms")
                .doesNotContain(f.checkout.toString());
    }
}
