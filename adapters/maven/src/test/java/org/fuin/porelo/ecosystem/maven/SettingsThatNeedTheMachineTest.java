package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a value Maven fills in from the machine disappears without a word. */
class SettingsThatNeedTheMachineTest extends UnusualCheckoutCase {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<mirrors><mirror><id>m</id><mirrorOf>${env.X}</mirrorOf>"
                        + "<url>https://m.example.org/</url></mirror></mirrors>",
                "<activeProfiles><activeProfile>${env.X}</activeProfile></activeProfiles>",
                "<localRepository>${env.X}/r</localRepository>",
            })
    void isNamed(String element) throws IOException {
        f.settings("<settings>" + element + "</settings>").pom("pom.xml", project("child", ""));

        assertThat(f.answer().unknowns())
                .as("Maven fills it in, and nothing here does")
                .anyMatch(
                        u ->
                                u.what().contains("${env.X}")
                                        && u.place().file().equals(".m2/settings.xml")
                                        && u.place().line() > 0);
    }

    @Test
    void aMirrorWithoutAUrlIsNamed() throws IOException {
        f.settings(
                        "<settings><mirrors><mirror><id>m</id><mirrorOf>*</mirrorOf></mirror>"
                                + "</mirrors></settings>")
                .pom("pom.xml", project("child", ""));

        assertThat(f.answer().unplaced())
                .as("a mirror of everything is not dropped silently")
                .anyMatch(u -> u.failure() && u.note().startsWith("mirror m: "));
    }

    @Test
    void aMirrorOfNothingNamedIsNamed() throws IOException {
        f.settings(
                        "<settings><mirrors><mirror><id>m</id>"
                                + "<url>https://m.example.org/</url></mirror></mirrors></settings>")
                .pom("pom.xml", project("child", ""));

        assertThat(f.answer().unplaced())
                .as("Maven refuses such settings")
                .anyMatch(u -> u.failure() && u.note().startsWith("mirror m: "));
    }
}
