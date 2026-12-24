package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.Test;

/** Harm prevented: a build stops on what nobody said it needs, or sends out what it does. */
class PluginNeedsTest extends DetectionCase {
    @Test
    void anAndroidModuleIsSaidUnlessItIsIncludedOnlyBehindACondition() throws IOException {
        f.write(
                        "settings.gradle.kts",
                        "if (System.getenv(\"ANDROID_HOME\") != null) {\n include(\":late\")\n}\ninclude(\":now\")")
                .write("late/build.gradle.kts", "plugins { id(\"com.android.library\") }")
                .write("now/build.gradle", "apply plugin: 'com.android.library'");

        assertThat(f.detect().unplaced())
                .extracting(Unplaced::file)
                .containsExactly("now/build.gradle");
    }

    @Test
    void documentationListedOnTheNextLinesIsFetched() throws IOException {
        f.write(
                        "build.gradle",
                        """
                        javadoc { options.links = [
                            'https://one.example/api/',
                            'https://two.example/api/'
                        ]
                        title = 'https://title.example' }
                        """)
                .write(
                        "a/build.gradle.kts",
                        "tasks.javadoc { links = listOf(\n \"https://three.example/\"\n) }");

        assertThat(f.values("host."))
                .containsExactlyInAnyOrder("one.example", "two.example", "three.example");
    }

    @Test
    void documentationNamedByAVariableIsFetchedWhereverItIsListed() throws IOException {
        f.write(
                        "build.gradle",
                        """
                        ext.javadocLinks = [
                            "https://one.example/api/",
                            "https://two.example/api/"
                        ] as String[]
                        ext.otherLinks = ["https://other.example/"]
                        """)
                .write(
                        "gradle/module.gradle",
                        "javadoc { options { links(rootProject.ext.javadocLinks) } }");

        assertThat(f.values("host.")).containsExactly("one.example", "two.example");
        assertThat(f.only("host.two.example").line())
                .as("the line of the address, not of the call")
                .isEqualTo(3);
        assertThat(f.detect().unplaced()).as("everything was read").isEmpty();
    }

    @Test
    void aNameThatShowsNoDocumentationAddressIsSaidOnceWhereItIsUsed() throws IOException {
        f.write(
                "build.gradle.kts",
                """
                val typed: List<String> = listOf("https://one.example/")
                extra["keyed"] = listOf("https://two.example/")
                val computed = baseLinks()
                tasks.javadoc { options {
                    links(typed)
                    links(rootProject.extra.keyed)
                    links(*computed)
                    links(computed)
                    links(project.nowhere)
                    links(file(docsFolder))
                } }
                """);

        assertThat(f.values("host."))
                .as("the names set to literals")
                .containsExactlyInAnyOrder("one.example", "two.example");
        assertThat(f.detect().unplaced())
                .as("one note for each other name, none for a folder")
                .satisfiesExactly(
                        one -> {
                            assertThat(one.note()).as("the name").contains("computed");
                            assertThat(one.line()).as("its first use").isEqualTo(7);
                        },
                        one -> {
                            assertThat(one.note()).as("the name").contains("nowhere");
                            assertThat(one.line()).as("its use").isEqualTo(9);
                        });
    }

    @Test
    void aBuildScansHostStaysClosedAndIsSaid() throws IOException {
        f.write("settings.gradle", "plugins {\n id 'com.gradle.develocity' version '4'\n}")
                .write(
                        "gradle/libs.versions.toml",
                        "[plugins]\nnative = { id = \"org.graalvm.buildtools.native\", version = \"1\" }\n")
                .write("build.gradle", "plugins { alias(libs.plugins.native) }");

        assertThat(f.values("host.")).noneMatch(host -> host.endsWith("gradle.com"));
        assertThat(f.detect().unplaced())
                .extracting(Unplaced::note)
                .as("the scan, and native-image through the catalog")
                .satisfiesExactlyInAnyOrder(
                        note -> assertThat(note).contains("scans-in.gradle.com"),
                        note -> assertThat(note).contains("native-image"));
    }
}
