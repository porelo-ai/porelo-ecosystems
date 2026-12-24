package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;

/** Harm prevented: a task's build stops on a host nobody opened, or one is opened for nothing. */
class RepositoriesTest extends DetectionCase {
    private List<String> examples() {
        return f.values("host.").stream().filter(h -> h.endsWith(".example")).toList();
    }

    @Test
    void aRepositoryInACommentAStringOrAPublishingBlockIsNone() throws IOException {
        f.write("settings.gradle.kts", "")
                .write(
                        "build.gradle.kts",
                        """
                        // repositories { maven("https://comment.example") }
                        /* repositories { maven("https://block.example") } */
                        val text = "repositories { maven(\\"https://string.example\\") } ${"}"}"
                        publishing { repositories { maven("https://publish.example") } }
                        configure<PublishingExtension> {
                            repositories { maven { url = uri("https://publish2.example") } }
                        }
                        subprojects {
                            repositories {
                                mavenCentral()
                                maven { url = uri("https://one.example/m2") }
                                maven("https://two.example/m2") // said
                                maven { url = uri(System.getenv("WHERE")) }
                            }
                        }
                        """);

        assertThat(examples()).containsExactly("one.example", "two.example");
        assertThat(f.values("host.")).as("mavenCentral()").contains("repo.maven.apache.org");
        assertThat(f.only("host.one.example").line()).as("its line").isEqualTo(11);
        assertThat(f.detect().unplaced())
                .as("the one address only the code makes")
                .singleElement()
                .satisfies(u -> assertThat(u.line()).isEqualTo(13));
    }

    @Test
    void groovysFormsOfARepositoryAreRead() throws IOException {
        f.write(
                "build.gradle",
                """
                buildscript { repositories { gradlePluginPortal() } }
                repositories {
                    maven { url 'https://a.example/x' }
                    maven { url "https://b.example/x" }
                    maven { setUrl("https://c.example/x") }
                    maven { url = new URI('https://d.example/x') }
                    maven { url = "file:///srv/m2" }
                    maven { url "libs" }
                    maven { url "$rootDir/libs" }
                }
                """);

        assertThat(examples()).containsExactly("a.example", "b.example", "c.example", "d.example");
        assertThat(f.values("host."))
                .as("the portal with the host it redirects to")
                .contains("plugins.gradle.org", "plugins-artifacts.gradle.org");
        assertThat(f.detect().unplaced()).as("a folder is no unknown host").isEmpty();
    }

    @Test
    void aRepositoryAddedWithoutABlockOfItsOwnIsRead() throws IOException {
        f.write("settings.gradle.kts", "")
                .write(
                        "gradle/shared.settings.gradle.kts",
                        """
                        listOf(pluginManagement.repositories, dependencyResolutionManagement.repositories).forEach {
                            it.maven {
                                url = uri("https://each.example/m2")
                            }
                        }
                        pluginManagement.repositories.gradlePluginPortal()
                        fun RepositoryHandler.corp() = maven { url = uri("https://function.example/m2") }
                        project.repositories.maven { url = uri("https://direct.example/m2") }
                        publishing.repositories.maven { url = uri("https://publish.example/m2") }
                        """);

        assertThat(examples())
                .containsExactlyInAnyOrder("each.example", "function.example", "direct.example");
        assertThat(f.values("host.")).contains("plugins.gradle.org");
    }

    @Test
    void aRepositoryUnderAConditionIsAnsweredAndSaysSo() throws IOException {
        f.write(
                "build.gradle.kts",
                """
                if (providers.environmentVariable("CI").isPresent) {
                    repositories { maven("https://ci.example/m2") }
                } else {
                    repositories { maven("https://else.example/m2") }
                }
                repositories { maven("https://always.example/m2") }
                """);

        assertThat(f.only("host.ci.example").note()).contains("set under a condition");
        assertThat(f.only("host.else.example").note()).contains("set under a condition");
        assertThat(f.only("host.always.example").note()).doesNotContain("condition");
    }

    @Test
    void aBlockThatOnlySoundsLikePublishingStillDownloads() throws IOException {
        f.write(
                "build.gradle",
                """
                configure(publishedProjects) { repositories { maven { url 'https://a.example/m2' } } }
                project(":publisher") { repositories { maven { url 'https://b.example/m2' } } }
                project(':uploads') { repositories { maven { url 'https://c.example/m2' } } }
                uploadArchives { repositories { maven { url 'https://no1.example/m2' } } }
                project.publishing { repositories { maven { url 'https://no2.example/m2' } } }
                extensions.configure('publishing') { repositories { maven { url 'https://no3.example' } } }
                """);

        assertThat(examples()).containsExactly("a.example", "b.example", "c.example");
    }

    @Test
    void aRepositoryIsReadInItsDotFormAtAnyLevel() throws IOException {
        f.write("settings.gradle", "dependencyResolutionManagement.repositories.google()\n")
                .write(
                        "build.gradle",
                        """
                        repositories.mavenCentral()
                        allprojects { repositories.maven { url = 'https://dot.example/m2' } }
                        repositories.maven('https://call.example/m2')
                        """);

        assertThat(f.values("host."))
                .contains("dl.google.com", "repo.maven.apache.org", "dot.example", "call.example");
    }

    @Test
    void anAddressTheCodeGoesOnWithIsAHostAndNoRepository() throws IOException {
        f.write("gradle.properties", "base=https://base.example/m2")
                .write(
                        "build.gradle",
                        """
                        repositories {
                            maven { url "https://h.example/repo/" + (snapshot ? 'a' : 'b') }
                            maven { url = uri('https://q.example/repo/'
                                + channel) }
                            maven { url = base + '/x' }
                            maven { url 'https://cut' + domain }
                        }
                        """);

        assertThat(examples()).containsExactly("h.example", "q.example", "base.example");
        assertThat(f.values("repository.")).as("a cut address matches none").isEmpty();
        assertThat(f.only("host.h.example").note()).contains("made by the build's code");
        assertThat(f.detect().unplaced()).as("a host that is cut").hasSize(1);
    }

    @Test
    void anAddressIsReadThroughThePropertyItNamesAndThePersonsWins() throws IOException {
        f.write("gradle.properties", "corpUrl=https://checkout.example/m2\nchannel=release\n")
                .own(".gradle/gradle.properties", "corpUrl=https://yours.example/m2\n")
                .write(
                        "build.gradle.kts",
                        """
                        repositories {
                            maven { url = uri("${property("corpUrl")}/a") }
                            maven { url = uri(providers.gradleProperty("corpUrl").get()) }
                            maven("https://m.example/$channel")
                            maven("https://$where/m2")
                        }
                        """);

        assertThat(examples()).containsExactly("yours.example", "m.example");
        assertThat(f.only("host.yours.example").origin()).isEqualTo(Finding.Origin.YOURS);
        assertThat(f.only("host.yours.example").file()).isEqualTo(".gradle/gradle.properties");
        assertThat(f.values("repository."))
                .as("only whole addresses are declared")
                .containsExactly("https://yours.example/m2/a", "https://yours.example/m2");
        assertThat(f.detect().unplaced()).as("the host nothing names").hasSize(1);
    }

    @Test
    void theDocumentationJavadocLinksToIsFetchedThoughItsPathHoldsAVersion() throws IOException {
        f.write(
                "build.gradle.kts",
                """
                tasks.javadoc { options {
                    links("https://docs.example/${libs.versions.x.get()}/api/")
                    linksOffline("https://offline.example/", "list")
                    title = "https://title.example"
                } }
                """);

        assertThat(examples()).containsExactly("docs.example");
    }

    @Test
    void anotherBuildInTheCheckoutIsNotReadButAnIncludedOneIs() throws IOException {
        f.write("settings.gradle", "pluginManagement { includeBuild 'logic' }")
                .write("logic/settings.gradle", "")
                .write(
                        "logic/src/main/kotlin/a.gradle.kts",
                        "repositories { maven(\"https://in.example\") }")
                .write(
                        "logic/src/test/resources/build.gradle",
                        "repositories { maven { url 'https://t.example' } }")
                .write(
                        "buildSrc/build.gradle",
                        "repositories { maven { url 'https://src.example' } }")
                .write("sample/settings.gradle", "")
                .write(
                        "sample/build.gradle",
                        "repositories { maven { url 'https://out.example' } }");

        assertThat(examples()).containsExactlyInAnyOrder("in.example", "src.example");
    }

    @Test
    void thePortalIsReachedOnlyWhereTheSettingsNameNoOtherPluginRepository() throws IOException {
        f.write("build.gradle", "plugins {\n    id 'com.example.x' version '1'\n}");
        assertThat(f.only("host.plugins.gradle.org").line()).as("Gradle's default").isEqualTo(2);

        f.write(
                "settings.gradle",
                "pluginManagement { repositories { maven { url 'https://p.example' } } }");
        assertThat(f.values("host.")).as("the one named").containsExactly("p.example");
    }

    @Test
    void thePersonsInitScriptIsTheirs() throws IOException {
        f.write("build.gradle", "")
                .own(
                        ".gradle/init.d/a.gradle",
                        "allprojects { repositories { maven { url 'https://own.example' } } }");

        assertThat(f.only("host.own.example").origin()).isEqualTo(Finding.Origin.YOURS);
    }

    @Test
    void aRepositorysKeyIsNoneMavensAdapterWritesForAnIdOfItsOwn() throws IOException {
        f.write(
                "build.gradle",
                "repositories { maven { name = 'corp'; url 'https://r.example/m2/' } }");

        assertThat(f.detect().findings())
                .extracting(Finding::key)
                .filteredOn(key -> key.startsWith("repository."))
                .singleElement()
                .satisfies(
                        key ->
                                assertThat(key)
                                        .as("its host and the digest of its address")
                                        .matches("repository\\.gradle-r-example-[0-9a-f]{8}"));
    }
}
