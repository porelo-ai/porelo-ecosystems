package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.Offer;
import org.fuin.porelo.ecosystem.api.OfferGone;
import org.fuin.porelo.ecosystem.api.Offers;
import org.junit.jupiter.api.Test;

/**
 * Harm prevented: Porelo stores the person's credential at another address, under another login or
 * from another file than the settings name, or takes a typed one for plain.
 */
class TheOffersTest extends DetectionCase {
    private static final String RELEASES = "https://repo.example.org/maven/releases/";
    private static final String GITLAB = "https://gitlab.example/api/v4/packages/maven/";

    @Test
    void eachOfferReachesPoreloWithItsAddressLoginAndPlace() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "app",
                                "<repositories><repository><id>corp</id><url>"
                                        + RELEASES
                                        + "</url></repository><repository><id>gl</id><url>"
                                        + GITLAB
                                        + "</url></repository></repositories>"))
                .settings(
                        """
                        <settings><servers>
                          <server><id>corp</id><username>builder</username><password>s3cr3t-plain</password></server>
                          <server><id>gl</id><configuration><httpHeaders><property>
                            <name>Private-Token</name><value>{s3cr3tEncrypted=}</value>
                          </property></httpHeaders></configuration></server>
                          <server><id>none</id><username>u</username><password>p</password></server>
                        </servers></settings>
                        """);

        Offers offers = new MavenEcosystem().offeredCredentials(f.checkout, f.home);

        assertThat(offers.offers())
                .as("the address with its path, the login apart from the secret, typed kept")
                .containsExactly(
                        new Offer(
                                "corp",
                                RELEASES,
                                Offer.Named.CHECKOUT,
                                Offer.Kind.BASIC,
                                "builder",
                                "",
                                ".m2/settings.xml",
                                2,
                                Offer.Origin.YOURS,
                                false),
                        new Offer(
                                "gl",
                                GITLAB,
                                Offer.Named.CHECKOUT,
                                Offer.Kind.HEADER,
                                "",
                                "Private-Token",
                                ".m2/settings.xml",
                                3,
                                Offer.Origin.YOURS,
                                true));
        assertThat(offers.notOffered()).as("a server no build reaches is not named").isEmpty();
        assertThat(offers.toString()).doesNotContainIgnoringCase("s3cr3t");
    }

    @Test
    void aServerThatCannotBeARecordReachesPoreloWithItsReason() throws IOException {
        f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                .settings(
                        """
                        <settings><servers>
                          <server><id>corp</id><password>s3cr3t-plain</password></server>
                        </servers></settings>
                        """);

        assertThat(new MavenEcosystem().offeredCredentials(f.checkout, f.home).notOffered())
                .as("named with why, at its place")
                .singleElement()
                .satisfies(
                        n -> {
                            assertThat(n.id()).isEqualTo("corp");
                            assertThat(n.reason()).contains("no username");
                            assertThat(n.file()).isEqualTo(".m2/settings.xml");
                            assertThat(n.line()).isEqualTo(2);
                            assertThat(n.origin()).isEqualTo(Offer.Origin.YOURS);
                        });
    }

    /**
     * Harm prevented: an offer from the machine's settings reaches the person as their own, or from
     * another file than the one that holds it.
     */
    @Test
    void anOfferFromTheMachinesSettingsNamesTheMachineAndItsFile() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "app",
                                "<repositories><repository><id>shared</id><url>"
                                        + RELEASES
                                        + "</url></repository><repository><id>bad</id><url>"
                                        + GITLAB
                                        + "</url></repository></repositories>"))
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
                <settings><servers>
                  <server><id>shared</id><username>machine</username><password>s3cr3t-g</password></server>
                  <server><id>bad</id><password>s3cr3t-b</password></server>
                </servers></settings>
                """);
        // Porelo's contract allows a relative file for a machine's offer; under the home, the
        // adapter names it relative to the home.
        String file =
                ".m2/wrapper/dists/apache-maven-3.9.15-bin/abc/apache-maven-3.9.15/conf/settings.xml";

        Offers offers = new MavenEcosystem().offeredCredentials(f.checkout, f.home);

        assertThat(offers.offers())
                .as("the machine as its origin, with the file that holds it")
                .containsExactly(
                        new Offer(
                                "shared",
                                RELEASES,
                                Offer.Named.CHECKOUT,
                                Offer.Kind.BASIC,
                                "machine",
                                "",
                                file,
                                2,
                                Offer.Origin.MACHINE,
                                false));
        assertThat(offers.notOffered())
                .singleElement()
                .satisfies(
                        n -> {
                            assertThat(n.id()).isEqualTo("bad");
                            assertThat(n.file()).isEqualTo(file);
                            assertThat(n.line()).isEqualTo(3);
                            assertThat(n.origin()).isEqualTo(Offer.Origin.MACHINE);
                        });
    }

    @Test
    void theSecretOfAPlainOfferIsAnswered() throws IOException {
        f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                .settings(
                        "<settings><servers><server><id>corp</id><username>builder</username>"
                                + "<password>s3cr3t-plain</password></server></servers></settings>");

        assertThat(new MavenEcosystem().offeredSecret(f.checkout, f.home, "corp"))
                .as("the password alone")
                .isEqualTo("s3cr3t-plain");
    }

    @Test
    void anOfferGoneIsTheContractsOfferGone() throws IOException {
        f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                .settings(
                        "<settings><servers><server><id>corp</id><username>builder</username>"
                                + "<password>{s3cr3tEncrypted=}</password></server></servers></settings>");

        assertThatThrownBy(() -> new MavenEcosystem().offeredSecret(f.checkout, f.home, "corp"))
                .as("a typed offer has no secret to give, and the wire says so by name")
                .isInstanceOfSatisfying(OfferGone.class, e -> assertThat(e.id()).isEqualTo("corp"))
                .message()
                .doesNotContain("s3cr3t");
    }

    @Test
    void aDirectoryWithoutAPomIsNotRecognizedForEither() {
        MavenEcosystem adapter = new MavenEcosystem();

        assertThatThrownBy(() -> adapter.offeredCredentials(f.checkout, f.home))
                .as("the contract tells this apart from no offers")
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.reason())
                                        .isEqualTo(EcosystemRefused.Reason.NOT_RECOGNIZED));
        assertThatThrownBy(() -> adapter.offeredSecret(f.checkout, f.home, "corp"))
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.reason())
                                        .isEqualTo(EcosystemRefused.Reason.NOT_RECOGNIZED));
    }
}
