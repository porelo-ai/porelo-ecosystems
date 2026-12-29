package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.fuin.porelo.ecosystem.maven.Fixture.parent;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.maven.model.building.DefaultModelBuilderFactory;
import org.apache.maven.model.building.FileModelSource;
import org.apache.maven.model.building.ModelProcessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UnusualPomsAndSettingsTest extends UnusualCheckoutCase {
    /** Harm prevented: a common pom is refused. */
    @Test
    void theRootDirectoryOutsideARepositoryRefusesNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "  <description>${project.rootDirectory}</description>\n"
                                + repository("r", "https://r.example.org/m")));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(hosts(answer)).as("the pom is answered").contains("r.example.org");
        assertThat(answer.unknowns())
                .as("nothing refused")
                .noneMatch(u -> u.why().contains("refused"));
    }

    /** Harm prevented: a local repository other than the build's fills a parent in. */
    @Test
    void aLocalRepositoryInMavenConfigIsWhereAParentIsFound() throws IOException {
        Path elsewhere = root.resolve("elsewhere-repository");
        Path parentPom = elsewhere.resolve("org/example/far/1/far-1.pom");
        Files.createDirectories(parentPom.getParent());
        Files.writeString(parentPom, project("far", repository("f", "https://far.example.org/m")));
        f.pom(".mvn/maven.config", "-Dmaven.repo.local=" + elsewhere + "\n")
                .pom("pom.xml", project("child", parent("far", "")));

        assertThat(hosts(f.answer())).as("the parent is read").contains("far.example.org");
    }

    /** Harm prevented: what the answer cannot follow in a file of options goes unsaid. */
    @ParameterizedTest
    @CsvSource({
        ".mvn/maven.config, -f",
        ".mvn/jvm.config, -javaagent:agent.jar",
    })
    void anOptionThatCannotBeFollowedIsNamed(String file, String option) throws IOException {
        f.pom(file, option + "\n").pom("pom.xml", project("child", ""));

        assertThat(f.answer().unplaced())
                .as("with its file and line")
                .anyMatch(
                        u ->
                                u.place().file().equals(file)
                                        && u.place().line() == 1
                                        && u.note().contains(option.split(" ")[0]));
    }

    /** Harm prevented: what the build ignores buries what the answer does name. */
    @ParameterizedTest
    @CsvSource({
        ".mvn/maven.config, -B",
        ".mvn/maven.config, -ntp",
        ".mvn/maven.config, -T1C",
        ".mvn/maven.config, -Daether.enhancedLocalRepository.split=true",
        ".mvn/jvm.config, --add-opens jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED",
        ".mvn/jvm.config, -Xmx2g",
    })
    void anOptionThatLeavesTheModelAloneIsNotNamed(String file, String option) throws IOException {
        f.pom(file, option + "\n").pom("pom.xml", project("child", ""));

        assertThat(f.answer().unplaced()).as("nothing to say about it").isEmpty();
    }

    /** Harm prevented: a refusal names the pom that asked, and not the pom it is about. */
    @Test
    void aParentRefusedByTheGuardIsTheOneNamed() throws IOException {
        String large = "<!-- " + "x".repeat(PomGuard.MAX_POM_BYTES) + " -->";
        f.localPom("org.example", "large", "1", large + project("large", ""))
                .pom("pom.xml", project("child", parent("large", "")));

        assertThat(f.answer().unplaced())
                .as("the guard's own refusal reaches the answer")
                .anyMatch(
                        u ->
                                u.failure()
                                        && u.place().file().endsWith("large-1.pom")
                                        && u.note().startsWith("refused"));
    }

    /** Harm prevented: each refused pom keeps a file open, for as long as the adapter runs. */
    @Test
    void aPomRefusedAtTheGuardHasItsStreamClosed() throws IOException {
        Path outside = Files.writeString(root.resolve("outside.xml"), project("o", ""));
        Files.createDirectories(f.localRepository());
        Places places = new Places(f.checkout, f.home, f.home.resolve(".m2/settings.xml"));
        ModelProcessor unused = new DefaultModelBuilderFactoryProbe().processor();
        PomGuard guard = new PomGuard(unused, places);
        AtomicBoolean closed = new AtomicBoolean();
        var in =
                new ByteArrayInputStream(new byte[0]) {
                    @Override
                    public void close() throws IOException {
                        closed.set(true);
                        super.close();
                    }
                };

        assertThatThrownBy(
                        () ->
                                guard.read(
                                        in,
                                        Map.of(
                                                ModelProcessor.SOURCE,
                                                new FileModelSource(outside.toFile()))))
                .as("nothing of it can be read")
                .hasMessageContaining("refused");

        assertThat(closed).as("the builder leaves closing to its reader").isTrue();
    }

    /** Harm prevented: a reactor of some thousand modules is refused as a whole. */
    @Test
    void anyNumberOfPomsIsRead() throws IOException {
        Path pom = Files.writeString(f.checkout.resolve("pom.xml"), project("a", ""));
        Places places = new Places(f.checkout, f.home, f.home.resolve(".m2/settings.xml"));
        PomGuard guard = new PomGuard(new DefaultModelBuilderFactoryProbe().processor(), places);
        byte[] bytes = Files.readAllBytes(pom);
        Map<String, Object> options =
                Map.of(ModelProcessor.SOURCE, new FileModelSource(pom.toFile()));

        for (int i = 0; i < 25_000; i++) {
            guard.read(new ByteArrayInputStream(bytes), options);
        }

        assertThat(guard.takeRefusals()).as("none refused for their number").isEmpty();
    }

    private static final class DefaultModelBuilderFactoryProbe extends DefaultModelBuilderFactory {
        ModelProcessor processor() {
            return newModelProcessor();
        }
    }
}
