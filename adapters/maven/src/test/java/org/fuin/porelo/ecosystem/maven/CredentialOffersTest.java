package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.maven.CredentialOffers.Answer;
import org.fuin.porelo.ecosystem.maven.CredentialOffers.Kind;
import org.fuin.porelo.ecosystem.maven.CredentialOffers.NotOffered;
import org.fuin.porelo.ecosystem.maven.CredentialOffers.Offer;
import org.fuin.porelo.ecosystem.maven.CredentialOffers.OfferGone;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CredentialOffersTest {
    private static final String RELEASES = "https://nexus.corp.example/repository/releases/";
    private static final String GITLAB = "https://gitlab.example/api/v4/packages/maven/";

    @TempDir Path root;
    Fixture f;

    @BeforeEach
    void setUp() throws IOException {
        f = new Fixture(root);
    }

    private Answer offers() throws IOException {
        return CredentialOffers.of(f.checkout, f.home);
    }

    private String secret(String id) throws IOException, OfferGone {
        return CredentialOffers.secret(f.checkout, f.home, id);
    }

    private static String servers(String... servers) {
        return "<settings><servers>" + String.join("", servers) + "</servers></settings>";
    }

    private static String server(String id, String body) {
        return "<server><id>" + id + "</id>" + body + "</server>";
    }

    private static String header(String name, String value) {
        return "<configuration><httpHeaders><property><name>"
                + name
                + "</name><value>"
                + value
                + "</value></property></httpHeaders></configuration>";
    }

    private Place yours(int line) {
        return new Place(".m2/settings.xml", line, Origin.YOURS);
    }

    /** Harm prevented: the person stores a credential that does not serve the repository. */
    @Nested
    class WhatIsOffered {
        @Test
        void aPlainPasswordIsOfferedAtTheRepositorysAddressWithItsLogin() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>builder</username>"
                                                    + "<password>s3cr3t-plain</password>")));

            assertThat(offers().offers())
                    .as("the address with its path, the login apart from the secret")
                    .containsExactly(
                            new Offer(
                                    "corp",
                                    RELEASES,
                                    Kind.BASIC,
                                    "builder",
                                    "",
                                    false,
                                    yours(1),
                                    Origin.CHECKOUT));
            assertThat(offers().notOffered()).isEmpty();
        }

        /**
         * Harm prevented: a build that reaches its repository with a password is told to store it
         * by hand, since a key beside the password made it look like a key's credential.
         */
        @Test
        void aKeyBesideAPasswordIsOfferedAsThePasswordMavenSendsOverHttps() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>builder</username>"
                                                    + "<password>s3cr3t-plain</password>"
                                                    + "<privateKey>/keys/k</privateKey>"
                                                    + "<passphrase>s3cr3t-pass</passphrase>")));

            assertThat(offers().offers())
                    .as("Maven's https transport sends the login and password, never the key")
                    .containsExactly(
                            new Offer(
                                    "corp",
                                    RELEASES,
                                    Kind.BASIC,
                                    "builder",
                                    "",
                                    false,
                                    yours(1),
                                    Origin.CHECKOUT));
            assertThat(offers().notOffered()).isEmpty();
            assertThat(offers().toString())
                    .as("neither the passphrase nor the key's path")
                    .doesNotContain("s3cr3t-pass")
                    .doesNotContain("/keys/k");
        }

        @Test
        void aKeyBesideAHeaderIsOfferedAsTheHeader() throws IOException {
            f.pom("pom.xml", project("app", repository("gl", GITLAB)))
                    .settings(
                            servers(
                                    server(
                                            "gl",
                                            header("Private-Token", "s3cr3t-token")
                                                    + "<privateKey>/keys/k</privateKey>")));

            assertThat(offers().offers())
                    .as("Maven's https transport sends the header, never the key")
                    .containsExactly(
                            new Offer(
                                    "gl",
                                    GITLAB,
                                    Kind.HEADER,
                                    "",
                                    "Private-Token",
                                    false,
                                    yours(1),
                                    Origin.CHECKOUT));
            assertThat(offers().notOffered()).isEmpty();
        }

        @Test
        void aHeaderIsOfferedByItsName() throws IOException {
            f.pom("pom.xml", project("app", repository("gl", GITLAB)))
                    .settings(servers(server("gl", header("Private-Token", "s3cr3t-token"))));

            assertThat(offers().offers())
                    .containsExactly(
                            new Offer(
                                    "gl",
                                    GITLAB,
                                    Kind.HEADER,
                                    "",
                                    "Private-Token",
                                    false,
                                    yours(1),
                                    Origin.CHECKOUT));
        }

        @Test
        void aMirrorIsOfferedInPlaceOfWhatItMirrors() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            """
                            <settings>
                              <mirrors><mirror>
                                <id>gl</id><mirrorOf>*</mirrorOf><url>%s</url>
                              </mirror></mirrors>
                              <servers>
                                <server><id>gl</id>%s</server>
                                <server><id>corp</id><username>u</username><password>p</password></server>
                              </servers>
                            </settings>
                            """
                                    .formatted(GITLAB, header("Private-Token", "s3cr3t-token")));

            assertThat(offers().offers())
                    .as("the build reaches the mirror alone, at the address the person wrote")
                    .extracting(Offer::id, Offer::address, Offer::addressFrom)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("gl", GITLAB, Origin.YOURS));
        }

        @Test
        void oneServerAtTwoAddressesIsOfferedForEach() throws IOException {
            f.pom(
                            "pom.xml",
                            project(
                                    "app",
                                    """
                                      <repositories>
                                        <repository><id>corp</id><url>%s</url></repository>
                                      </repositories>
                                      <pluginRepositories>
                                        <pluginRepository><id>corp</id><url>https://plugins.corp.example/m/</url></pluginRepository>
                                      </pluginRepositories>
                                    """
                                            .formatted(RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>u</username><password>p</password>")));

            assertThat(offers().offers())
                    .extracting(Offer::address)
                    .containsExactlyInAnyOrder(RELEASES, "https://plugins.corp.example/m/");
        }

        @Test
        void twoServersAtOneAddressAreBothOffered() throws IOException {
            f.pom(
                            "pom.xml",
                            project(
                                    "app",
                                    """
                                      <repositories>
                                        <repository><id>a</id><url>%s</url></repository>
                                        <repository><id>b</id><url>%s</url></repository>
                                      </repositories>
                                    """
                                            .formatted(RELEASES, RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "a",
                                            "<username>reader</username><password>p</password>"),
                                    server(
                                            "b",
                                            "<username>writer</username><password>q</password>")));

            assertThat(offers().offers())
                    .as("the choice is the person's")
                    .extracting(Offer::id, Offer::login)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("a", "reader"),
                            org.assertj.core.groups.Tuple.tuple("b", "writer"));
        }

        @Test
        void anEncryptedOrFilledInSecretIsTypedByThePerson() throws IOException {
            f.pom(
                            "pom.xml",
                            project(
                                    "app",
                                    """
                                      <repositories>
                                        <repository><id>enc</id><url>https://enc.example/m/</url></repository>
                                        <repository><id>env</id><url>https://env.example/m/</url></repository>
                                        <repository><id>expr</id><url>https://expr.example/m/</url></repository>
                                        <repository><id>hdr</id><url>https://hdr.example/m/</url></repository>
                                      </repositories>
                                    """))
                    .settings(
                            servers(
                                    server(
                                            "enc",
                                            "<username>u</username><password>{s3cr3tMaven3=}</password>"),
                                    server(
                                            "env",
                                            "<username>u</username><password>${env.REPO_TOKEN}</password>"),
                                    server(
                                            "expr",
                                            "<username>u</username><password>${repo.s3cr3t}</password>"),
                                    server("hdr", header("Private-Token", "{s3cr3tMaven3=}"))));

            assertThat(offers().offers())
                    .as("Porelo decrypts nothing and reads no environment of the build")
                    .extracting(Offer::id, Offer::typed)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("enc", true),
                            org.assertj.core.groups.Tuple.tuple("env", true),
                            org.assertj.core.groups.Tuple.tuple("expr", true),
                            org.assertj.core.groups.Tuple.tuple("hdr", true));
        }

        @Test
        void aServerOfTheGlobalSettingsIsTheMachinesAndGivesWayToThePersons() throws Exception {
            f.pom(
                            "pom.xml",
                            project(
                                    "app",
                                    """
                                      <repositories>
                                        <repository><id>corp</id><url>%s</url></repository>
                                        <repository><id>shared</id><url>https://shared.example/m/</url></repository>
                                      </repositories>
                                    """
                                            .formatted(RELEASES)))
                    .pom(
                            ".mvn/wrapper/maven-wrapper.properties",
                            "distributionUrl = https\\://x.example.org/apache-maven-3.9.15-bin.zip\n")
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>mine</username><password>p</password>")));
            Path conf =
                    f.home.resolve(
                            ".m2/wrapper/dists/apache-maven-3.9.15-bin/abc/apache-maven-3.9.15/conf");
            Files.createDirectories(conf);
            Files.writeString(
                    conf.resolve("settings.xml"),
                    servers(
                            server("corp", "<username>global</username><password>g</password>"),
                            server(
                                    "shared",
                                    "<username>machine</username><password>g</password>")));

            assertThat(offers().offers())
                    .extracting(Offer::id, Offer::login, o -> o.place().origin())
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("corp", "mine", Origin.YOURS),
                            org.assertj.core.groups.Tuple.tuple(
                                    "shared", "machine", Origin.MACHINE));
            assertThat(secret("corp"))
                    .as("the person's own secret, not the machine's")
                    .isEqualTo("p");
            assertThat(secret("shared")).as("the machine's, which nothing hides").isEqualTo("g");
        }

        @Test
        void ofOneIdInOneFileTheLastServerIsOfferedAsMavenSendsIt() throws Exception {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            """
                            <settings><servers>
                              <server><id>corp</id><username>old</username><password>s3cr3t-old</password></server>
                              <server><id>corp</id><username>new</username><password>s3cr3t-new</password></server>
                            </servers></settings>
                            """);

            assertThat(offers().offers())
                    .as(
                            "Maven adds each server in turn, the last of an id replacing the one before")
                    .extracting(Offer::login, Offer::place)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("new", yours(3)));
            assertThat(secret("corp")).isEqualTo("s3cr3t-new");
        }

        @Test
        void anIdMavenFillsInIsTheServerItNames() throws Exception {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .pom(".mvn/maven.config", "-Drepo.id=corp\n")
                    .pom(
                            ".mvn/wrapper/maven-wrapper.properties",
                            "distributionUrl = https\\://x.example.org/apache-maven-3.9.15-bin.zip\n")
                    .settings(
                            servers(
                                    server(
                                            "${repo.id}",
                                            "<username>mine</username><password>s3cr3t-mine</password>")));
            Path conf =
                    f.home.resolve(
                            ".m2/wrapper/dists/apache-maven-3.9.15-bin/abc/apache-maven-3.9.15/conf");
            Files.createDirectories(conf);
            Files.writeString(
                    conf.resolve("settings.xml"),
                    servers(server("corp", "<username>global</username><password>g</password>")));

            assertThat(offers().offers())
                    .as("the person's server, its id filled in from the checkout's maven.config")
                    .extracting(Offer::login, o -> o.place().origin())
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("mine", Origin.YOURS));
            assertThat(secret("corp")).isEqualTo("s3cr3t-mine");
        }
    }

    /** Harm prevented: a checkout plants a credential the person stores as their own. */
    @Nested
    class TheCheckoutsSettings {
        @Test
        void aSettingsFileOfTheCheckoutIsNeverOfferedFrom() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .pom(".mvn/maven.config", "-s\nci/settings.xml\n")
                    .pom(
                            "ci/settings.xml",
                            servers(server("corp", "<username>u</username><password>p</password>")))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>u</username><password>p</password>")));

            assertThat(offers().offers()).as("Maven reads only the checkout's file").isEmpty();
            assertThat(offers().notOffered()).isEmpty();
        }
    }

    /** Harm prevented: a server the build needs is silently missing from what is offered. */
    @Nested
    class WhatIsNotOffered {
        private List<NotOffered> refused(String body) throws IOException {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(servers(server("corp", body)));
            Answer answer = offers();
            assertThat(answer.offers()).as("nothing offered for " + body).isEmpty();
            return answer.notOffered();
        }

        @Test
        void aPrivateKeyIsNamed() throws IOException {
            assertThat(
                            refused(
                                    "<privateKey>/keys/s3cr3t-key</privateKey>"
                                            + "<passphrase>s3cr3t-pass</passphrase>"))
                    .singleElement()
                    .satisfies(
                            n -> {
                                assertThat(n.id()).isEqualTo("corp");
                                assertThat(n.reason()).contains("private key");
                                assertThat(n.place()).isEqualTo(yours(1));
                            });
        }

        @Test
        void aKeyBesideAPasswordAndAHeaderIsNamedForSendingBoth() throws IOException {
            assertThat(
                            refused(
                                    "<username>u</username><password>s3cr3t-p</password>"
                                            + header("X-Token", "s3cr3t-h")
                                            + "<privateKey>/keys/k</privateKey>"))
                    .singleElement()
                    .satisfies(
                            n -> assertThat(n.reason()).contains("both a password and a header"));
        }

        @Test
        void aKeyBesideSeveralHeadersIsNamedForTheHeaders() throws IOException {
            assertThat(
                            refused(
                                    "<configuration><httpHeaders>"
                                            + "<property><name>A</name><value>s3cr3t-a</value></property>"
                                            + "<property><name>B</name><value>s3cr3t-b</value></property>"
                                            + "</httpHeaders></configuration>"
                                            + "<privateKey>/keys/k</privateKey>"))
                    .singleElement()
                    .satisfies(n -> assertThat(n.reason()).contains("several headers"));
        }

        @Test
        void severalHeadersAreNamed() throws IOException {
            assertThat(
                            refused(
                                    "<configuration><httpHeaders>"
                                            + "<property><name>A</name><value>s3cr3t-a</value></property>"
                                            + "<property><name>B</name><value>s3cr3t-b</value></property>"
                                            + "</httpHeaders></configuration>"))
                    .singleElement()
                    .satisfies(n -> assertThat(n.reason()).contains("several headers"));
        }

        @Test
        void aPasswordBesideAHeaderIsNamed() throws IOException {
            assertThat(
                            refused(
                                    "<username>u</username><password>s3cr3t-plain</password>"
                                            + header("X-Custom", "s3cr3t-header")))
                    .singleElement()
                    .satisfies(n -> assertThat(n.reason()).contains("both"));
        }

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "",
                    "X_Token",
                    "X.Token",
                    "Xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
                })
        void aHeaderNamePoreloCannotSendIsNamed(String name) throws IOException {
            assertThat(refused(header(name, "s3cr3t-header")))
                    .as("Porelo sends a header named by letters, digits and hyphens, at most 64")
                    .singleElement()
                    .satisfies(n -> assertThat(n.reason()).contains("header name"));
        }

        @Test
        void aPasswordWithNoUsernameIsNamed() throws IOException {
            assertThat(refused("<password>s3cr3t-plain</password>"))
                    .singleElement()
                    .satisfies(n -> assertThat(n.reason()).contains("no username"));
        }

        @Test
        void aUsernameFromAnExpressionIsNamed() throws IOException {
            assertThat(refused("<username>${env.USER}</username><password>s3cr3t-plain</password>"))
                    .singleElement()
                    .satisfies(n -> assertThat(n.reason()).contains("expression"));
        }

        @Test
        void aKeyBesideAPasswordOverAnAddressThatIsNotHttpsIsNamed() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", "http://nexus.corp.example/m/")))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>u</username><password>p</password>"
                                                    + "<privateKey>/k</privateKey>")));

            assertThat(offers().notOffered())
                    .singleElement()
                    .satisfies(n -> assertThat(n.reason()).contains("not https"));
        }

        @Test
        void anAddressThatIsNotHttpsIsNamed() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", "http://nexus.corp.example/m/")))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>u</username><password>p</password>")));

            assertThat(offers().notOffered())
                    .singleElement()
                    .satisfies(n -> assertThat(n.reason()).contains("not https"));
        }

        @Test
        void anAddressOnThisMachinesLoopbackIsOffered() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", "http://127.0.0.1:8081/m/")))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>u</username><password>p</password>")));

            assertThat(offers().offers())
                    .extracting(Offer::address)
                    .containsExactly("http://127.0.0.1:8081/m/");
        }

        @Test
        void aProxysCredentialIsNamed() throws IOException {
            f.pom("pom.xml", project("app", ""))
                    .settings(
                            """
                            <settings><proxies><proxy>
                              <id>out</id><active>true</active><protocol>https</protocol>
                              <host>proxy.example.org</host><port>3128</port>
                              <username>u</username><password>s3cr3t-proxy</password>
                            </proxy></proxies></settings>
                            """);

            assertThat(offers().offers()).isEmpty();
            assertThat(offers().notOffered())
                    .singleElement()
                    .satisfies(
                            n -> {
                                assertThat(n.id()).isEqualTo("out");
                                assertThat(n.reason()).contains("proxy");
                            });
        }

        @Test
        void aServerNoRepositoryNamesIsNeitherOfferedNorNamed() throws IOException {
            f.pom("pom.xml", project("app", ""))
                    .settings(
                            servers(
                                    server(
                                            "unused",
                                            "<username>u</username><password>p</password>")));

            assertThat(offers()).isEqualTo(new Answer(List.of(), List.of()));
        }
    }

    /** Harm prevented: a secret reaches anything but the one confirmed offer's reply. */
    @Nested
    class TheSecret {
        @Test
        void aBasicCredentialsSecretIsItsPasswordAlone() throws Exception {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>builder</username>"
                                                    + "<password>s3cr3t &amp; plain</password>")));

            assertThat(secret("corp")).as("never user:password").isEqualTo("s3cr3t & plain");
        }

        @Test
        void aKeyBesideAPasswordAnswersThePasswordNeverThePassphrase() throws Exception {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>builder</username>"
                                                    + "<password>s3cr3t-plain</password>"
                                                    + "<privateKey>/keys/k</privateKey>"
                                                    + "<passphrase>s3cr3t-pass</passphrase>")));

            assertThat(secret("corp")).isEqualTo("s3cr3t-plain");
        }

        @Test
        void aKeyBesideAHeaderAnswersTheHeadersValue() throws Exception {
            f.pom("pom.xml", project("app", repository("gl", GITLAB)))
                    .settings(
                            servers(
                                    server(
                                            "gl",
                                            header("Private-Token", "s3cr3t-token")
                                                    + "<privateKey>/keys/k</privateKey>")));

            assertThat(secret("gl")).isEqualTo("s3cr3t-token");
        }

        @Test
        void aHeaderCredentialsSecretIsItsValue() throws Exception {
            f.pom("pom.xml", project("app", repository("gl", GITLAB)))
                    .settings(servers(server("gl", header("Private-Token", "s3cr3t-token"))));

            assertThat(secret("gl")).isEqualTo("s3cr3t-token");
        }

        @Test
        void aTypedOfferIsNeverAnswered() throws IOException {
            f.pom("pom.xml", project("app", repository("enc", RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "enc",
                                            "<username>u</username>"
                                                    + "<password>{s3cr3tMaven3=}</password>")));

            assertThatThrownBy(() -> secret("enc"))
                    .as("the encrypted text is no password")
                    .isInstanceOf(OfferGone.class)
                    .hasMessageNotContaining("s3cr3t");
        }

        @Test
        void aServerNotOfferedIsNeverAnswered() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            servers(
                                    server("corp", "<username>u</username><password>p</password>"),
                                    server(
                                            "unused",
                                            "<username>u</username><password>s3cr3t</password>"),
                                    server(
                                            "key",
                                            "<privateKey>/k</privateKey><passphrase>s3cr3t</passphrase>")));

            assertThatThrownBy(() -> secret("unused")).isInstanceOf(OfferGone.class);
            assertThatThrownBy(() -> secret("key")).isInstanceOf(OfferGone.class);
            assertThatThrownBy(() -> secret("missing")).isInstanceOf(OfferGone.class);
        }

        @Test
        void anOfferGoneSinceItWasMadeIsNotAnswered() throws Exception {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>u</username><password>p</password>")));
            assertThat(offers().offers()).hasSize(1);
            f.settings(
                    servers(
                            server(
                                    "corp",
                                    "<username>u</username><password>{s3cr3tMaven3=}</password>")));

            assertThatThrownBy(() -> secret("corp"))
                    .as("the settings are read again when the secret is asked")
                    .isInstanceOf(OfferGone.class);
        }

        @Test
        void theOffersHoldNoSecret() throws IOException {
            f.pom("pom.xml", project("app", repository("corp", RELEASES)))
                    .settings(
                            servers(
                                    server(
                                            "corp",
                                            "<username>u</username><password>s3cr3t-plain</password>"),
                                    server(
                                            "x",
                                            header("A", "s3cr3t-x") + header("B", "s3cr3t-y"))));

            assertThat(offers().toString()).doesNotContain("s3cr3t");
            assertThat(ServerSecrets.read(f.home.resolve(".m2/settings.xml"), id -> id).toString())
                    .as("not even as the values are held")
                    .doesNotContain("s3cr3t");
        }
    }
}
