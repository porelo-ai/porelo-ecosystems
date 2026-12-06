package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.properties;

import java.io.IOException;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;

/** Harm prevented: a build runs out of memory in a box sized without asking it. */
class MemoryTest extends DetectionCase {
    @Test
    void theJvmConfigsHeapIsNamed() throws IOException {
        f.pom("pom.xml", project("child", "")).pom(".mvn/jvm.config", "-Dx=1\n-Xmx4g\n");

        Finding memory = only("memory.maven");

        assertThat(memory.value()).isEqualTo("4g");
        assertThat(memory.part()).isEqualTo(Finding.Part.RULES);
        assertThat(memory.line()).isEqualTo(2);
    }

    @Test
    void theLargestHeapAnyModulesTestsAskForIsNamed() throws IOException {
        String runner =
                plugin(
                        "org.apache.maven.plugins",
                        "maven-surefire-plugin",
                        "<configuration><argLine>-ea -Xmx512m</argLine></configuration>");
        f.pom("pom.xml", project("root", runner + "<modules><module>a</module></modules>"))
                .pom("a/pom.xml", project("a", properties("argLine", "-Xmx2g")));

        assertThat(only("memory.tests").value()).as("2g is above 512m").isEqualTo("2g");
    }
}
