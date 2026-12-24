package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.EcosystemContracts;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: Porelo refuses the adapter, or a broken file costs the person every answer. */
class GradleEcosystemTest extends DetectionCase {
    @Test
    void itDescribesTheServiceWithoutOfferingCredentials() {
        assertThat(new GradleEcosystem().describe().checked(EcosystemContracts.KNOWN).asMap())
                .as("what Porelo reads before it calls the adapter")
                .isEqualTo(
                        Map.of(
                                "adapter",
                                "gradle",
                                "services",
                                List.of(
                                        Map.of(
                                                "name",
                                                "build-tool",
                                                "contract",
                                                "Ecosystem",
                                                "version",
                                                "5.0",
                                                "functions",
                                                List.of("detect", "configure", "resolve"),
                                                "credentialKinds",
                                                List.of("basic", "header")))));
    }

    @Test
    void aDirectoryWithoutAScriptOfGradlesIsNotRecognized() throws IOException {
        f.write("pom.xml", "<project/>").write("sub/build.gradle", "");

        assertThatThrownBy(f::detect)
                .as("the contract tells this apart from an empty answer")
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.reason())
                                        .isEqualTo(EcosystemRefused.Reason.NOT_RECOGNIZED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "\"${", "/*", "'''", "url ", "id(\"a\") version ", "((", "\\u"})
    @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aBrokenScriptIsReadToItsEnd(String repeated) throws IOException {
        f.write("settings.gradle", "repositories { maven { url 'https://first.example/m2' } }\n")
                .write("build.gradle", repeated.repeat(20_000));

        assertThat(f.values("host.")).as("the other script still counts").contains("first.example");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "jvmToolchain(21)\n",
                "jvmToolchain(21) ",
                "JavaLanguageVersion.of(",
                "repositories { credentials(",
                "include 'a',\n",
                "include 'a',\n\n",
                "links ",
                "links(",
                "{ repositories { url 'x' } ",
                "repositories { maven { url=f(",
                "repositories { maven { credentials(PasswordCredentials) ",
                "{ x() } "
            })
    @Timeout(value = 8, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aScriptOfTheLargestSizeIsReadInSeconds(String repeated) throws IOException {
        String large = "javadoc\n" + repeated.repeat(1024 * 1024 / repeated.length() - 10);
        f.write("settings.gradle", large);

        assertThat(f.detect().findings()).as("an answer").isNotEmpty();
    }

    @Test
    @Timeout(value = 8, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void blanksWithoutEndAreReadInSeconds() throws IOException {
        String blanks = " ".repeat(200_000);
        f.write(
                "build.gradle",
                "repositories { maven { url"
                        + blanks
                        + "x\n name"
                        + blanks
                        + "x\n credentials(PasswordCredentials)\n sourceCompatibility"
                        + blanks
                        + "x\n mavenCentral"
                        + blanks
                        + "x } }");

        assertThat(f.detect().findings()).as("an answer").isNotEmpty();
    }

    @Test
    void whatIsLeftOutIsNamed() throws IOException {
        f.wrapper("9.5.1")
                .write("settings.gradle", "\nincludeBuild '../elsewhere'")
                .write("d/".repeat(33) + "build.gradle", "")
                .own(".gradle/init.d/large.gradle", "x".repeat(1024 * 1024 + 1))
                .own(".gradle/gradle.properties", "a=\\uZZZZ");

        assertThat(f.detect().unplaced())
                .extracting(u -> u.file() + ":" + u.line())
                .containsExactlyInAnyOrder(
                        "settings.gradle:2",
                        "d/".repeat(31) + "d:0",
                        ".gradle/init.d/large.gradle:0",
                        ".gradle/gradle.properties:0");
    }

    @Test
    void aPackageNamedBuildHoldsScriptsAndABuildsOutputNone() throws IOException {
        f.write("build.gradle", "")
                .write(
                        "buildSrc/src/main/kotlin/org/build/a.gradle.kts",
                        "repositories { maven(\"https://package.example\") }")
                .write("build/b.gradle", "repositories { maven { url 'https://output.example' } }");

        assertThat(f.values("host.")).contains("package.example").doesNotContain("output.example");
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void whatCannotBeReadIsNamedAndTheRestIsAnswered() throws IOException {
        f.wrapper("9.5.1")
                .write("build.gradle", "// " + "x".repeat(1024 * 1024))
                .write("settings.gradle", "")
                .write("gradle/libs.versions.toml", "a = " + "[".repeat(500_000))
                .write("gradle.properties", "a=\\uZZZZ");

        Detection answer = f.detect();

        assertThat(answer.unplaced())
                .extracting(Unplaced::file)
                .as("a file too large, one nested without end and one with a broken escape")
                .containsExactlyInAnyOrder(
                        "build.gradle", "gradle/libs.versions.toml", "gradle.properties");
        assertThat(f.only("gradle.version").value()).as("the rest").isEqualTo("9.5.1");
    }
}
