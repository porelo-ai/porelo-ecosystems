package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Repository;
import org.junit.jupiter.api.Test;

/** Harm prevented: a task's pip cannot reach what the broker serves it. */
class ConfigureTest {
    @Test
    void noRepositoryNeedsNoFile() {
        assertThat(new PipEcosystem().configure(List.of()))
                .as("the task keeps pip's defaults")
                .isEmpty();
    }

    @Test
    void eachIndexIsAskedThroughTheBroker() {
        List<File> files =
                new PipEcosystem()
                        .configure(
                                List.of(
                                        new Repository("extra-1", "http://127.0.0.1:9421/extra-1/"),
                                        new Repository("index", "http://127.0.0.1:9421/index/"),
                                        new Repository(
                                                "extra-2-simple",
                                                "http://127.0.0.1:9421/extra-2-simple/")));

        assertThat(files)
                .as("one pip.conf in the task's home, holding no credential")
                .containsExactly(
                        new File(
                                ".config/pip/pip.conf",
                                """
                                [global]
                                index-url = http://127.0.0.1:9421/index/
                                extra-index-url =
                                    http://127.0.0.1:9421/extra-1/
                                    http://127.0.0.1:9421/extra-2-simple/simple/
                                """,
                                false));
    }
}
