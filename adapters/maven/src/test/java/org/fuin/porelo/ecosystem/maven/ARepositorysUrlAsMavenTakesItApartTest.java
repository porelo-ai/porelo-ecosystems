package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a repository the person's mirror covers is answered as reached directly. */
class ARepositorysUrlAsMavenTakesItApartTest extends UnusualCheckoutCase {
    private final Mirrors external =
            new Mirrors(
                    List.of(
                            new UserSettings.Mirror(
                                    "m",
                                    "https://m.example.org/",
                                    "external:*",
                                    "*",
                                    false,
                                    new Place("", 0, Origin.MACHINE))));
    private final Mirrors externalHttp =
            new Mirrors(
                    List.of(
                            new UserSettings.Mirror(
                                    "m",
                                    "https://m.example.org/",
                                    "external:http:*",
                                    "*",
                                    false,
                                    new Place("", 0, Origin.MACHINE))));

    @ParameterizedTest
    @ValueSource(strings = {" https://other.example.org/m", "https://LOCALHOST/m"})
    void aUrlMavenTakesForExternalIsMirrored(String url) {
        assertThat(external.of("r", url, "default"))
                .as("as Maven's own pattern takes it apart")
                .isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://localhost/m", "https://127.0.0.1/m", "file:///m"})
    void aLocalUrlIsNotExternal(String url) {
        assertThat(external.of("r", url, "default")).as("local stays direct").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://a.example.org/", "dav:http://a.example.org/", "DAV://a/"})
    void everyHttpProtocolOfMavensIsExternalHttp(String url) {
        assertThat(externalHttp.of("r", url, "default")).as("as Maven lists them").isPresent();
    }
}
