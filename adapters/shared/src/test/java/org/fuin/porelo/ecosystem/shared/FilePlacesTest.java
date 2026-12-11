package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Harm prevented: the person is told a value stands in their own file when the checkout or the
 * machine wrote it, or is shown the machine's paths.
 */
class FilePlacesTest {
    @TempDir Path root;
    private Path checkout;
    private Path home;
    private Path settings;

    @BeforeEach
    void lay() throws IOException {
        home = Files.createDirectories(root.resolve("home"));
        checkout = Files.createDirectories(home.resolve("work/project"));
        settings = file(home.resolve(".m2/settings.xml"));
    }

    private static Path file(Path at) throws IOException {
        Files.createDirectories(at.getParent());
        return Files.writeString(at, "");
    }

    @Test
    void aFileInTheCheckoutIsTheCheckoutsRelativeToIt() throws IOException {
        Path pom = file(checkout.resolve("sub/pom.xml"));

        assertThat(new FilePlaces(checkout, home, settings).of(pom, 4))
                .isEqualTo(new Place("sub/pom.xml", 4, Origin.CHECKOUT));
    }

    @Test
    void thePersonsSettingsAreTheirsRelativeToTheHome() {
        assertThat(new FilePlaces(checkout, home, settings).of(settings, 2))
                .isEqualTo(new Place(".m2/settings.xml", 2, Origin.YOURS));
    }

    @Test
    void aFileUnderTheHomeNotNamedAsTheirsIsTheMachines() throws IOException {
        Path other = file(home.resolve(".m2/toolchains.xml"));

        assertThat(new FilePlaces(checkout, home, settings).of(other, 1))
                .isEqualTo(new Place(".m2/toolchains.xml", 1, Origin.MACHINE));
    }

    @Test
    void aSettingsFileNamedAsTheirsOutsideTheHomeIsTheMachines() throws IOException {
        Path global = file(root.resolve("etc/settings.xml"));

        assertThat(new FilePlaces(checkout, home, settings, global).of(global, 3))
                .as("named by its whole path")
                .isEqualTo(new Place(global.toRealPath().toString(), 3, Origin.MACHINE));
    }

    @Test
    void aSettingsFileInTheCheckoutIsTheCheckoutsThoughNamedAsTheirs() throws IOException {
        Path own = file(checkout.resolve("settings.xml"));

        assertThat(new FilePlaces(checkout, home, own).of(own, 5))
                .isEqualTo(new Place("settings.xml", 5, Origin.CHECKOUT));
    }

    @Test
    void aLinkIntoTheCheckoutIsPlacedWhereItLeads() throws IOException {
        Path pom = file(checkout.resolve("pom.xml"));
        Path link = Files.createSymbolicLink(home.resolve("pom-link.xml"), pom);

        assertThat(new FilePlaces(checkout, home).of(link, 1))
                .isEqualTo(new Place("pom.xml", 1, Origin.CHECKOUT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"jar:file:/x.jar!/settings.xml", "relative/pom.xml", "\0"})
    void aSourceNamingNoFileIsTheMachinesWithNoFile(String location) {
        assertThat(new FilePlaces(checkout, home).of(location, 9))
                .isEqualTo(new Place("", 0, Origin.MACHINE));
    }

    @Test
    void noSourceIsTheMachinesWithNoFile() {
        assertThat(new FilePlaces(checkout, home).of((String) null, 9))
                .isEqualTo(new Place("", 0, Origin.MACHINE));
    }

    @Test
    void aMessageNamesTheCheckoutAndTheHomeNotTheirPaths() throws IOException {
        FilePlaces places = new FilePlaces(checkout, home);
        String message =
                places.checkout() + "/pom.xml reads " + home.toRealPath() + "/.m2/settings.xml";

        assertThat(places.withoutThePaths(message))
                .isEqualTo("<checkout>/pom.xml reads <home>/.m2/settings.xml");
    }
}
