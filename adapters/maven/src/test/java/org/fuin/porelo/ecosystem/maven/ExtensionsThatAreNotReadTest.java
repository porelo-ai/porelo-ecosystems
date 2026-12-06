package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.parent;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: the real build differs from the answer, and nothing says why. */
class ExtensionsThatAreNotReadTest extends UnusualCheckoutCase {

    @Test
    void aManagedExtensionNothingUsesChangesNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "  <build><pluginManagement><plugins><plugin><groupId>g</groupId>"
                                + "<artifactId>e</artifactId><version>1</version>"
                                + "<extensions>true</extensions></plugin></plugins>"
                                + "</pluginManagement></build>\n"));

        assertThat(f.answer().unplaced()).as("no build uses it").isEmpty();
    }

    @Test
    void aManagedExtensionABuildUsesIsNamed() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "  <build><pluginManagement><plugins><plugin><groupId>g</groupId>"
                                + "<artifactId>e</artifactId><version>1</version>"
                                + "<extensions>true</extensions></plugin></plugins>"
                                + "</pluginManagement><plugins><plugin><groupId>g</groupId>"
                                + "<artifactId>e</artifactId></plugin></plugins></build>\n"));

        assertThat(f.answer().unplaced()).as("the build loads it").isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<build><extensions><extension><groupId>g</groupId><artifactId>e</artifactId>"
                        + "<version>1</version></extension></extensions></build>",
                "<build><plugins><plugin><groupId>g</groupId><artifactId>e</artifactId>"
                        + "<version>1</version><extensions>true</extensions></plugin></plugins>"
                        + "</build>",
            })
    void anExtensionInAPomIsNamed(String build) throws IOException {
        f.pom("pom.xml", project("child", "  " + build + "\n"));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(answer.unplaced())
                .as("and the pom is named with its line")
                .anyMatch(u -> u.place().file().equals("pom.xml") && u.place().line() > 0);
    }

    @Test
    void anExtensionInAParentIsNamed() throws IOException {
        f.pom(
                        "parent/pom.xml",
                        project(
                                "parent",
                                "  <build><extensions><extension><groupId>g</groupId>"
                                        + "<artifactId>e</artifactId><version>1</version>"
                                        + "</extension></extensions></build>\n"))
                .pom("pom.xml", project("child", parent("parent", "parent/pom.xml")));

        RepositoryHostsAnswer answer = f.answer();

        assertThat(answer.unplaced())
                .as("and the parent is named")
                .anyMatch(u -> u.place().file().equals("parent/pom.xml"));
    }

    @Test
    void aPluginWithExtensionsOffChangesNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "  <build><plugins><plugin><groupId>g</groupId><artifactId>e</artifactId>"
                                + "<version>1</version><extensions>false</extensions></plugin>"
                                + "</plugins></build>\n"));

        assertThat(f.answer().unplaced()).as("no extension is loaded").isEmpty();
    }
}
