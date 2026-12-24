package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;

/** Harm prevented: a password of the person's stands in a draft, a log or a project file. */
class CredentialNamesTest extends DetectionCase {
    private static final String SECRET = "invented-s3cr3t";

    @Test
    void aPasswordPropertyAnswersItsNameOnly() throws IOException {
        f.own(
                        ".gradle/gradle.properties",
                        "corpUser=" + SECRET + "1\ncorpPassword=" + SECRET + "\n")
                .write(
                        "build.gradle",
                        """
                        repositories {
                            maven {
                                url 'https://corp.example/m2'
                                credentials {
                                    username = findProperty('corpUser')
                                    password corpPassword
                                }
                            }
                        }
                        """);

        Detection answer = f.detect();

        assertThat(answer.toString()).as("no value in the whole answer").doesNotContain(SECRET);
        Finding password = f.only("credential.corpPassword");
        assertThat(password.value()).as("its name").isEqualTo("corpPassword");
        assertThat(password.file()).isEqualTo(".gradle/gradle.properties");
        assertThat(password.line()).isEqualTo(2);
        assertThat(f.values("credential.")).containsExactly("corpUser", "corpPassword");
    }

    @Test
    void aPasswordWrittenIntoAScriptOrAnAddressStaysThere() throws IOException {
        f.own(
                        ".gradle/gradle.properties",
                        "token="
                                + SECRET
                                + "\nfull=https://u:"
                                + SECRET
                                + "@p.example/m2?t="
                                + SECRET
                                + "\n")
                .write(
                        "build.gradle",
                        """
                        repositories {
                            maven {
                                url 'https://me:invented-s3cr3t@a.example/m2?key=invented-s3cr3t'
                                credentials { username 'me'; password 'invented-s3cr3t' }
                            }
                            maven { url "https://b.example/$token/m2" }
                            maven { url "https://me:$token@c.example/m2" }
                            maven { url full }
                        }
                        apply from: 'https://me:invented-s3cr3t@d.example/x.gradle'
                        """);

        assertThat(f.values("host."))
                .containsExactly("a.example", "b.example", "c.example", "p.example", "d.example");
        assertThat(f.detect().toString()).as("no secret anywhere").doesNotContain(SECRET);
    }

    @Test
    void credentialsByIdentityNameThePropertiesGradleReads() throws IOException {
        f.write(
                "settings.gradle.kts",
                """
                dependencyResolutionManagement { repositories { maven {
                    name = "corp"
                    url = uri("https://corp.example/m2")
                    credentials(PasswordCredentials::class)
                } } }
                """);

        assertThat(f.values("credential.")).containsExactly("corpUsername", "corpPassword");
        assertThat(f.detect().unplaced())
                .as("Gradle checks them before the init script can fill them")
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.line()).isEqualTo(4);
                            assertThat(u.note()).contains("corpUsername and corpPassword");
                        });
    }

    @Test
    void headerCredentialsByNameNeedBothPropertiesAndWithABlockNone() throws IOException {
        f.write(
                "build.gradle",
                """
                repositories {
                    maven { name = 'a'; url 'https://a.example'; credentials(HttpHeaderCredentials) }
                    maven { name = 'b'; url 'https://b.example'
                        credentials(HttpHeaderCredentials) { name = 'T'; value = findProperty('tok') } }
                }
                """);

        assertThat(f.values("credential."))
                .containsExactly("aAuthHeaderName", "aAuthHeaderValue", "tok");
        assertThat(f.detect().unplaced()).as("only the one by name stops a build").hasSize(1);
    }
}
