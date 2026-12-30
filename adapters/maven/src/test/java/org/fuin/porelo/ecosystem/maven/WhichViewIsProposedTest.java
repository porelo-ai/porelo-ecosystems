package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a task without the program's window, or one a library makes a person pay for. */
class WhichViewIsProposedTest extends DetectionCase {
    private static final String JAVAFX = dependency("org.openjfx", "javafx-controls", "");
    private static final String PROGRAM =
            plugin(
                    "org.apache.maven.plugins",
                    "maven-jar-plugin",
                    "<configuration><archive><manifest><mainClass>a.A</mainClass></manifest>"
                            + "</archive></configuration>");
    private static final String BOOT =
            plugin("org.springframework.boot", "spring-boot-maven-plugin", "");
    private static final String QUARKUS = plugin("io.quarkus.platform", "quarkus-maven-plugin", "");
    private static final String WINDOW =
            "package a;\nimport javax.swing.*;\nclass A { JFrame f = new JFrame(); }\n";

    @Test
    void aJavaFxLibraryProposesNoView() throws IOException {
        f.pom("pom.xml", Fixture.project("a", JAVAFX));

        assertThat(views()).isEmpty();
    }

    @Test
    void aJavaFxProgramOpensAWindow() throws IOException {
        f.pom("pom.xml", Fixture.project("a", JAVAFX + PROGRAM));

        assertThat(views()).singleElement().asString().startsWith("false pom.xml:");
    }

    @ParameterizedTest
    @CsvSource({
        "org.apache.maven.plugins, maven-assembly-plugin, archive/manifest/mainClass",
        "org.apache.maven.plugins, maven-shade-plugin, transformers/transformer/mainClass",
        "org.apache.maven.plugins, maven-jar-plugin, archive/manifestEntries/Main-Class",
        "org.openjfx, javafx-maven-plugin, mainClass",
        "com.akathist.maven.plugins.launch4j, launch4j-maven-plugin, classPath/mainClass",
        "org.codehaus.mojo, appassembler-maven-plugin, programs/program/mainClass",
        "org.panteleyev, jpackage-maven-plugin, mainClass"
    })
    void aSwingProgramOpensAWindow(String group, String artifact, String path) throws IOException {
        String setting = "a.A";
        for (String name : List.of(path.split("/")).reversed()) {
            setting = "<" + name + ">" + setting + "</" + name + ">";
        }
        String execution =
                "<executions><execution><configuration>"
                        + setting
                        + "</configuration></execution></executions>";
        f.pom("pom.xml", Fixture.project("a", plugin(group, artifact, execution)))
                .pom("src/main/java/a/A.java", WINDOW);

        assertThat(views()).containsExactly("false src/main/java/a/A.java:3");
    }

    @Test
    void aMainClassInAProfileOnlyTheMachineDecidesMakesAProgramToo() throws IOException {
        String profile =
                "<profiles><profile><id>p</id><activation>%s</activation>%s</profile></profiles>";
        f.pom(
                "pom.xml",
                Fixture.project(
                        "a",
                        JAVAFX
                                + profile.formatted(
                                        "<property><name>demo</name></property>", PROGRAM)));

        assertThat(views()).as("one the person turns on").isEmpty();

        f.pom(
                "pom.xml",
                Fixture.project(
                        "a",
                        JAVAFX + profile.formatted("<os><family>!mac</family></os>", PROGRAM)));

        assertThat(views()).singleElement().asString().startsWith("false pom.xml:");
    }

    @ParameterizedTest
    @CsvSource({
        "jpackage, true",
        "${java.home}/bin/jpackage, true",
        "C:\\\\jdk\\\\jpackage.exe, true",
        "jlink, false",
        "java, false"
    })
    void aProgramPackedByJpackageThroughTheExecPluginOpensAWindow(String command, boolean window)
            throws IOException {
        String packed =
                plugin(
                        "org.codehaus.mojo",
                        "exec-maven-plugin",
                        "<executions><execution><configuration><executable>"
                                + command
                                + "</executable></configuration></execution></executions>");
        String profile =
                "<profiles><profile><id>win</id><activation><os><family>windows</family></os>"
                        + "</activation>%s</profile></profiles>";
        for (String build : List.of(packed, profile.formatted(packed))) {
            f.pom("pom.xml", Fixture.project("a", JAVAFX + build));

            assertThat(views()).as(build).hasSize(window ? 1 : 0);
        }
    }

    @Test
    void aSwingLibraryProposesNoView() throws IOException {
        f.pom("pom.xml", Fixture.project("a", "")).pom("src/main/java/a/A.java", WINDOW);

        assertThat(views()).isEmpty();
    }

    @Test
    void aMainClassThatOnlyRunsAGeneratorMakesNoProgram() throws IOException {
        f.pom(
                        "pom.xml",
                        Fixture.project(
                                "a",
                                plugin(
                                        "org.codehaus.mojo",
                                        "exec-maven-plugin",
                                        "<configuration><mainClass>a.Gen</mainClass>"
                                                + "</configuration>")))
                .pom("src/main/java/a/A.java", WINDOW);

        assertThat(views()).isEmpty();
    }

    @Test
    void theWindowMayStandInAnotherModuleInItsOwnSourceFolder() throws IOException {
        f.pom(
                        "pom.xml",
                        Fixture.project(
                                "root",
                                "<modules><module>app</module><module>ui</module></modules>"))
                .pom("app/pom.xml", Fixture.project("app", PROGRAM))
                .pom(
                        "ui/pom.xml",
                        Fixture.project(
                                "ui", "<build><sourceDirectory>java</sourceDirectory></build>"))
                .pom("ui/java/a/A.java", WINDOW);

        assertThat(views()).containsExactly("false ui/java/a/A.java:3");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<scope>test</scope>",
                "<scope>provided</scope>",
                "<optional>true</optional>"
            })
    void aLibraryTheProgramDoesNotBringIsNoSign(String how) throws IOException {
        f.pom(
                "pom.xml",
                Fixture.project("a", dependency("org.openjfx", "javafx-controls", how) + PROGRAM));

        assertThat(views()).isEmpty();
    }

    @Test
    void aLibraryThatIsOnlyManagedIsNoSignAndItsManagedScopeCounts() throws IOException {
        String managed =
                "<dependencyManagement>"
                        + dependency("org.openjfx", "javafx-controls", "<scope>test</scope>")
                        + "</dependencyManagement>";
        f.pom("pom.xml", Fixture.project("a", managed + PROGRAM));

        assertThat(views()).as("managed alone").isEmpty();

        f.pom(
                "pom.xml",
                Fixture.project(
                        "a", managed + JAVAFX.replace("<version>1</version>", "") + PROGRAM));

        assertThat(views()).as("for the tests by its management").isEmpty();
    }

    @Test
    void aDemoModuleProposesNoView() throws IOException {
        f.pom(
                        "pom.xml",
                        Fixture.project(
                                "root", JAVAFX + "<modules><module>lib-demo</module></modules>"))
                .pom("lib-demo/pom.xml", Fixture.project("demo", JAVAFX + PROGRAM));

        assertThat(views()).isEmpty();
    }

    @Test
    void aServiceWithoutPagesProposesNoView() throws IOException {
        f.pom(
                        "pom.xml",
                        Fixture.project(
                                "a",
                                dependency(
                                                "org.springframework.boot",
                                                "spring-boot-starter-web",
                                                "")
                                        + BOOT))
                .pom("src/main/resources/index.html", "");

        assertThat(views()).as("a file no address leads to").isEmpty();
    }

    @Test
    void aProgramWithTemplatesNeedsABrowserAndALibraryDoesNot() throws IOException {
        String thymeleaf =
                dependency("org.springframework.boot", "spring-boot-starter-thymeleaf", "");
        String qute = dependency("io.quarkus", "quarkus-rest-qute", "");
        for (String library : List.of(thymeleaf + QUARKUS, qute + BOOT, thymeleaf, qute)) {
            f.pom("pom.xml", Fixture.project("a", library));

            assertThat(views()).as("without its framework: %s", library).isEmpty();
        }
        for (String program : List.of(thymeleaf + BOOT, qute + QUARKUS)) {
            f.pom("pom.xml", Fixture.project("a", program));

            assertThat(views()).as(program).singleElement().asString().startsWith("true pom.xml:");
        }
    }

    @Test
    void aStaticPageIsLookedForWhereTheFrameworkServesIt() throws IOException {
        f.pom("pom.xml", Fixture.project("a", QUARKUS))
                .pom("src/main/resources/static/index.html", "");

        assertThat(views()).as("Spring Boot's folder").isEmpty();

        f.pom("src/main/resources/META-INF/resources/index.html", "");

        assertThat(views())
                .containsExactly("true src/main/resources/META-INF/resources/index.html:0");

        f.pom("pom.xml", Fixture.project("a", BOOT));

        assertThat(views())
                .as("Spring Boot serves that folder too, and first")
                .containsExactly("true src/main/resources/META-INF/resources/index.html:0");
    }

    @Test
    void vaadinNeedsABrowserAlsoBesideAWindow() throws IOException {
        f.pom(
                        "pom.xml",
                        Fixture.project(
                                "root", "<modules><module>a</module><module>b</module></modules>"))
                .pom("a/pom.xml", Fixture.project("a", JAVAFX + PROGRAM))
                .pom(
                        "b/pom.xml",
                        Fixture.project("b", plugin("com.vaadin", "vaadin-maven-plugin", "")));

        assertThat(views()).singleElement().asString().startsWith("true b/pom.xml:");
    }

    private static String dependency(String group, String artifact, String more) {
        return "<dependencies><dependency><groupId>%s</groupId><artifactId>%s</artifactId><version>1</version>%s</dependency></dependencies>\n"
                .formatted(group, artifact, more);
    }

    private List<String> views() {
        return detect().findings().stream()
                .filter(one -> one.part() == Finding.Part.VIEW)
                .map(one -> one.value() + " " + one.file() + ":" + one.line())
                .toList();
    }
}
