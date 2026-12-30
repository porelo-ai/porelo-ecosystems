package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.SourceSearch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a task without the program's window, or one a library makes a person pay for. */
class WhichViewIsProposedTest extends DetectionCase {
    private static final String WINDOW =
            "package a;\nimport javax.swing.JFrame;\nclass A extends JFrame {}\n";
    private static final String APPLICATION = "plugins {\n id 'application'\n}\n";
    private static final String BOOT =
            "plugins { id 'org.springframework.boot' version '4.1.0' }\n";

    @Test
    void aSwingLibraryProposesNoView() throws IOException {
        f.write("build.gradle", "plugins { id 'java-library' }")
                .write("src/main/java/a/A.java", WINDOW);

        assertThat(views()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "plugins { id 'application' }",
                "plugins {\n application\n}",
                "apply plugin: 'application'",
                "mainClassName = 'a.A'",
                "application { mainClass.set(\"a.A\") }",
                "jar { manifest { attributes 'Main-Class': 'a.A' } }"
            })
    void aSwingProgramOpensAWindow(String program) throws IOException {
        f.write("build.gradle", program).write("src/main/java/a/A.java", WINDOW);

        assertThat(views()).containsExactly("false src/main/java/a/A.java:3");
    }

    @Test
    void theWindowMayStandInAnotherModuleAndInAnOlderLayout() throws IOException {
        f.write("settings.gradle", "include 'app', 'ui'")
                .write("app/build.gradle", APPLICATION)
                .write("ui/build.gradle", "")
                .write("ui/src/a/A.java", WINDOW);

        assertThat(views()).containsExactly("false ui/src/a/A.java:3");
    }

    @Test
    void aProgramThatOnlyUsesSwingsClassesProposesNoView() throws IOException {
        f.write("build.gradle", APPLICATION)
                .write("src/main/java/a/A.java", "import javax.swing.Icon;\nclass A {}")
                .write("src/main/java/a/B.java", "class B { JFrame f = new JFrame(); }")
                .write("src/test/java/a/C.java", WINDOW);

        assertThat(views()).as("no one main source holds both").isEmpty();
    }

    @Test
    void aBuildThatOnlyRunsAGeneratorIsNoProgram() throws IOException {
        f.write(
                        "build.gradle",
                        "tasks.register('generate', JavaExec) {\n mainClass = 'a.Generator'\n}")
                .write("src/main/java/a/A.java", WINDOW);

        assertThat(views()).isEmpty();
    }

    @Test
    void theSearchEndsWithNoProposal() throws IOException {
        f.write("build.gradle", APPLICATION).write("src/main/java/b/A.java", WINDOW);
        for (int i = 0; i < SourceSearch.MOST_FILES - 1; i++) {
            f.write("src/main/java/a/A" + i + ".java", "");
        }

        assertThat(views()).as("the last file read").hasSize(1);

        f.write("src/main/java/a/B.java", "");

        assertThat(views()).as("one file further").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "plugins { id 'org.openjfx.javafxplugin' version '1' }",
                "dependencies { implementation 'org.openjfx:javafx-controls:25' }",
                "dependencies { implementation group: 'org.openjfx', name: 'javafx-fxml' }",
                "dependencies { implementation(libs.fx.controls) }"
            })
    void aJavaFxProgramOpensAWindowAndALibraryDoesNot(String javafx) throws IOException {
        f.write(
                        "gradle/libs.versions.toml",
                        "[libraries]\nfx-controls = { module = \"org.openjfx:javafx-controls\" }\n")
                .write("build.gradle", javafx);

        assertThat(views()).as("a library").isEmpty();

        f.write("build.gradle", javafx + "\napply plugin: 'application'\n");

        assertThat(views()).as("a program").containsExactly("false build.gradle:1");
    }

    @Test
    void javaFxForTheTestsAloneIsNoSign() throws IOException {
        f.write(
                "build.gradle",
                APPLICATION
                        + "dependencies { testImplementation 'org.openjfx:javafx-controls:25' }");

        assertThat(views()).isEmpty();
    }

    @Test
    void anIdePluginNamedInTheCatalogOpensTheIde() throws IOException {
        f.write(
                        "gradle/libs.versions.toml",
                        "[plugins]\nide = { id = \"org.jetbrains.intellij.platform\", version = \"3\" }\n")
                .write("build.gradle.kts", "plugins {\n alias(libs.plugins.ide)\n}");

        assertThat(views()).containsExactly("false build.gradle.kts:2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"compose.desktop {\n}", "compose { desktop { } }"})
    void aComposeProgramOpensAWindowAndALibraryDoesNot(String block) throws IOException {
        String plugin = "plugins { id(\"org.jetbrains.compose\") }\n";
        f.write(
                "build.gradle.kts",
                plugin + "dependencies { implementation(compose.desktop.currentOs) }");

        assertThat(views()).as("a library").isEmpty();

        f.write("build.gradle.kts", plugin + block);

        assertThat(views()).as("a program").containsExactly("false build.gradle.kts:2");
    }

    @Test
    void aSpringBootServiceWithoutPagesProposesNoView() throws IOException {
        f.write(
                        "build.gradle",
                        BOOT
                                + "dependencies { implementation"
                                + " 'org.springframework.boot:spring-boot-starter-web' }")
                .write("src/main/resources/templates/mail.html", "");

        assertThat(views()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"thymeleaf", "freemarker", "mustache"})
    void aSpringBootProgramWithTemplatesNeedsABrowser(String engine) throws IOException {
        String library =
                "dependencies {\n implementation 'org.springframework.boot:spring-boot-starter-"
                        + engine
                        + "'\n}";
        f.write("build.gradle", BOOT + library);

        assertThat(views()).containsExactly("true build.gradle:3");

        f.write("build.gradle", library);

        assertThat(views()).as("without Spring Boot's plugin").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"static", "public"})
    void aStaticPageOfASpringBootProgramNeedsABrowser(String folder) throws IOException {
        String page = "web/src/main/resources/" + folder + "/index.html";
        f.write("settings.gradle", "include 'web'").write("web/build.gradle", BOOT).write(page, "");

        assertThat(views()).containsExactly("true " + page + ":0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"javafx.controls", "transitive javafx.fxml", "static javafx.controls"})
    void aProgramThatNamesJavaFxOnlyInItsModuleFileOpensAWindow(String required)
            throws IOException {
        f.write("settings.gradle", "include 'gui'")
                .write("gui/build.gradle", APPLICATION)
                .write(
                        "gui/src/main/java/module-info.java",
                        "module a {\n    /*\n    requires javafx.controls;\n    */\n    // requires javafx.controls;\n    requires "
                                + required
                                + ";\n}\n");

        assertThat(views()).containsExactly("false gui/src/main/java/module-info.java:6");
    }

    @Test
    void aModuleMayMakeItsProgramByAPluginOfTheBuildsOwn() throws IOException {
        f.write("settings.gradle", "include 'gui', 'controls'")
                .write("buildSrc/src/main/groovy/my.app.gradle", "plugins { id 'application' }")
                .write("controls/build.gradle", "plugins { id 'java-library' }")
                .write(
                        "controls/src/main/java/module-info.java",
                        "module b { requires javafx.controls; }")
                .write("buildSrc/src/main/groovy/my.gui.gradle", "plugins { id 'my.app' }")
                .write("gui/build.gradle", "plugins { id 'my.gui' }")
                .write("gui/src/main/java/module-info.java", "module a { requires javafx.fxml; }");

        assertThat(views()).containsExactly("false gui/src/main/java/module-info.java:1");
    }

    @Test
    void aLibraryModuleBesideAProgramProposesNoView() throws IOException {
        f.write("settings.gradle", "include 'cli', 'controls'")
                .write("cli/build.gradle", APPLICATION)
                .write("cli/src/main/java/module-info.java", "module a { requires javafx.base; }")
                .write("controls/build.gradle", "plugins { id 'java-library' }")
                .write(
                        "controls/src/main/java/module-info.java",
                        "module b { requires javafx.controls; }");

        assertThat(views()).isEmpty();
    }

    @Test
    void vaadinNeedsABrowserAlsoBesideAWindow() throws IOException {
        f.write("settings.gradle", "include 'a', 'b'")
                .write("a/build.gradle", APPLICATION)
                .write("a/src/main/java/a/A.java", WINDOW)
                .write("b/build.gradle", "plugins { id 'com.vaadin' version '25' }");

        assertThat(views()).containsExactly("true b/build.gradle:1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"id 'com.vaadin' version '25'", "id('org.jetbrains.intellij')"})
    void aPluginOnlyNamedForTheModulesIsNoSignUntilOneAppliesIt(String plugin) throws IOException {
        f.write("build.gradle", "plugins {\n " + plugin + " apply false\n id 'java'\n}");

        assertThat(views()).isEmpty();

        f.write("build.gradle", "plugins {\n " + plugin + "; id 'a' apply false\n}");

        assertThat(views()).hasSize(1);
    }

    @Test
    void aSampleModuleProposesNoView() throws IOException {
        f.write("settings.gradle", "include 'samples:swing'")
                .write("samples/swing/build.gradle", APPLICATION)
                .write("samples/swing/src/main/java/a/A.java", WINDOW)
                .write("demo/build.gradle", "plugins { id 'com.vaadin' version '25' }");

        assertThat(views()).isEmpty();
    }

    private List<String> views() {
        return f.detect().findings().stream()
                .filter(one -> one.part() == Finding.Part.VIEW)
                .map(one -> one.value() + " " + one.file() + ":" + one.line())
                .toList();
    }
}
