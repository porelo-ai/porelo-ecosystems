package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Harm prevented: Gradle does not start in a task, or compiles with a JDK the build refuses. */
class TheJdkTest extends DetectionCase {
    @Test
    void aToolchainTooOldToRunGradleStandsBesideAJdkThatRunsIt() throws IOException {
        f.wrapper("9.5.1")
                .write(
                        "build.gradle",
                        "java { toolchain { languageVersion = JavaLanguageVersion.of(8) } }");

        assertThat(f.only("gradle.java.version").value()).as("runs Gradle 9").isEqualTo("25");
        assertThat(f.only("gradle.toolchain.8").value()).as("compiles the build").isEqualTo("8");
        assertThat(f.values("package."))
                .containsExactly("openjdk-25-jdk-headless", "openjdk-8-jdk-headless");
    }

    @ParameterizedTest
    @CsvSource({
        "4.10, 8",
        "5.0, 11",
        "7.2, 11",
        "7.3, 17",
        "8.4, 17",
        "8.5, 21",
        "9.0.0, 21",
        "9.1.0, 25"
    })
    void withNothingAskedTheNewestLongTermJdkThisGradleRunsOn(String gradle, String java)
            throws IOException {
        f.wrapper(gradle).write("build.gradle", "");

        assertThat(f.only("gradle.java.version").value()).isEqualTo(java);
    }

    @ParameterizedTest
    @CsvSource({
        "sourceCompatibility = '1.8', 8.4, 8",
        "sourceCompatibility = JavaVersion.VERSION_17, 9.5.1, 17",
        "targetCompatibility 21, 8.4, 17",
        "sourceCompatibility = JavaVersion.VERSION_1_8, 9.5.1, 25"
    })
    void theCompatibilityRunsGradleWhereItCan(String said, String gradle, String java)
            throws IOException {
        f.wrapper(gradle).write("build.gradle", said);

        assertThat(f.only("gradle.java.version").value()).isEqualTo(java);
    }

    @Test
    void aToolchainIsReadThroughTheCatalogAndTheNewestRunsGradle() throws IOException {
        f.wrapper("9.5.1")
                .write("settings.gradle.kts", "include(\":a\")")
                .write(
                        "gradle/libs.versions.toml",
                        "[versions]\nokio = \"3\"\njdk-main = { strictly = \"21\" }\nold_one = \"11\"\n")
                .write(
                        "build.gradle.kts",
                        "java { toolchain { languageVersion.set("
                                + "libs.versions.jdk.main.map(JavaLanguageVersion::of)) } }")
                .write("a/build.gradle.kts", "kotlin { jvmToolchain(17) }")
                .write(
                        "b/build.gradle.kts",
                        "languageVersion = libs.versions.old.one.map { JavaLanguageVersion.of(it) }");

        Finding java = f.only("gradle.java.version");
        assertThat(java.value()).isEqualTo("21");
        assertThat(java.file())
                .as("where the version stands")
                .isEqualTo("gradle/libs.versions.toml");
        assertThat(java.line()).isEqualTo(3);
        assertThat(f.values("gradle.toolchain.")).containsExactly("11", "17");
    }

    @Test
    void theDaemonsPinRunsGradleAndAComputedToolchainIsDownloaded() throws IOException {
        f.wrapper("9.5.1")
                .write(JavaNeeds.DAEMON, "#generated\ntoolchainVersion=25\n")
                .write(
                        "settings.gradle.kts",
                        "plugins { id(\"org.gradle.toolchains.foojay-resolver-convention\") version \"1\" }")
                .write(
                        "build.gradle",
                        "[8, 11].each { v -> x { languageVersion = JavaLanguageVersion.of(v)\n"
                                + " vendor = JvmVendorSpec.AZUL } }");

        assertThat(f.only("gradle.java.version").value()).isEqualTo("25");
        assertThat(f.values("gradle.toolchain.")).as("no version is guessed").isEmpty();
        assertThat(f.values("host.")).contains("api.foojay.io", "cdn.azul.com");
        assertThat(f.detect().unplaced())
                .extracting(Unplaced::note)
                .as("nobody checked what Gradle fetches")
                .anySatisfy(note -> assertThat(note).contains("nobody checked", "Java4Shell"));
    }

    @Test
    void aComputedToolchainNothingDownloadsIsNamed() throws IOException {
        f.wrapper("9.5.1").write("build.gradle", "\nJavaLanguageVersion.of(javaVersion)");

        assertThat(f.values("host.")).doesNotContain("api.foojay.io");
        assertThat(f.detect().unplaced())
                .singleElement()
                .satisfies(u -> assertThat(u.line()).as("its line").isEqualTo(2));
    }

    @Test
    void aVendorCountsOnlyFromTheSameBlockOrStatement() throws IOException {
        f.wrapper("9.5.1")
                .write(
                        "build.gradle.kts",
                        """
                        kotlin.jvmToolchain(17)
                        val other = javaToolchains.launcherFor {
                            languageVersion.set(libs.versions.x.map { JavaLanguageVersion.of(it) })
                            vendor.set(JvmVendorSpec.AZUL)
                        }
                        """)
                .write("gradle/libs.versions.toml", "[versions]\nx = \"21\"\n");

        assertThat(f.only("gradle.java.version").value()).as("no vendor's").isEqualTo("17");
        assertThat(f.values("gradle.toolchain.")).as("21 is Azul's").isEmpty();
        assertThat(f.detect().unplaced()).hasSize(1);
    }

    @Test
    void aDaemonOfAnotherVendorIsWhatGradleDownloads() throws IOException {
        f.wrapper("9.5.1")
                .write("build.gradle", "")
                .write(
                        JavaNeeds.DAEMON,
                        "toolchainUrl.LINUX.X86_64=https\\://jdk.example/a\n"
                                + "toolchainUrl.MAC_OS.X86_64=https\\://mac.example/a\n"
                                + "toolchainVendor=AMAZON\ntoolchainVersion=21\n");

        assertThat(f.values("host.")).contains("jdk.example").doesNotContain("mac.example");
        assertThat(f.only("gradle.java.version").value())
                .as("only starts Gradle, whose daemon runs on the other")
                .isEqualTo("25");
        assertThat(f.detect().unplaced())
                .singleElement()
                .satisfies(u -> assertThat(u.note()).contains("AMAZON", "nobody checked"));
    }

    @Test
    void aDaemonOfAnotherVendorWithoutAnAddressIsNamed() throws IOException {
        f.wrapper("9.5.1")
                .write("build.gradle", "")
                .write(JavaNeeds.DAEMON, "toolchainVendor=AMAZON\ntoolchainVersion=21\n");

        assertThat(f.detect().unplaced())
                .singleElement()
                .satisfies(u -> assertThat(u.note()).contains("must stand in the image"));
    }

    /** Harm prevented: a build waits for a JDK's host, and the draft says nothing downloads one. */
    @Test
    void aResolverThatASettingsConventionPluginAppliesDownloadsAComputedToolchain()
            throws IOException {
        f.wrapper("9.5.1")
                .write(
                        "settings.gradle.kts",
                        "pluginManagement { includeBuild(\"gradle/plugins\") }\n"
                                + "plugins { id(\"our\") }")
                .write("gradle/plugins/settings.gradle.kts", "")
                .write(
                        "gradle/plugins/src/main/kotlin/our.settings.gradle.kts",
                        "plugins { id(\"org.gradle.toolchains.foojay-resolver-convention\") }")
                .write("build.gradle", "\nJavaLanguageVersion.of(javaVersion)");

        assertThat(f.values("host.")).as("where Gradle asks for it").contains("api.foojay.io");
        assertThat(f.detect().unplaced())
                .as("the JDK nobody checked")
                .singleElement()
                .satisfies(u -> assertThat(u.note()).contains("nobody checked"));
    }
}
