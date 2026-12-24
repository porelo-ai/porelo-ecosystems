package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Repository;
import org.junit.jupiter.api.Test;

/** Harm prevented: a task's Gradle goes past the broker, or a name breaks every build in it. */
class ConfigureTest {
    private static final String ADDRESS = "https://corp.example/m2/";
    private static final String BROKER = "http://127.0.0.1:9420/corp/";

    @Test
    void aRepositoryReachedAtItsOwnAddressNeedsNoFile() {
        assertThat(configure(new Repository(RepositoryName.of(ADDRESS), ADDRESS))).isEmpty();
        assertThat(configure()).isEmpty();
    }

    @Test
    void aBrokersAddressStandsInTheInitScriptByTheRepositorysName() {
        String name = RepositoryName.of(ADDRESS);

        assertThat(configure(new Repository(name, BROKER)))
                .singleElement()
                .satisfies(
                        file -> {
                            assertThat(file.path())
                                    .isEqualTo(".gradle/init.d/porelo-repositories.gradle");
                            assertThat(file.ownerOnly()).as("it holds no credential").isFalse();
                            assertThat(file.content())
                                    .contains("    '" + name + "': '" + BROKER + "',\n")
                                    .doesNotContain("/* repositories */");
                        });
    }

    @Test
    void anAddressCannotLeaveItsQuotes() {
        String name = RepositoryName.of(ADDRESS);

        assertThat(configure(new Repository(name, "http://127.0.0.1/'\\\n")).get(0).content())
                .contains("    '" + name + "': 'http://127.0.0.1/\\'\\\\\\n',\n");
    }

    @Test
    void aRepositoryOfAnotherAdapterIsNoneOfGradles() {
        assertThat(configure(new Repository("corp", BROKER), new Repository("gradle-x", BROKER)))
                .as("a Gradle repository can bear the same name at another address")
                .isEmpty();
    }

    @Test
    void anAddressHasOneNameHoweverItsEndAndItsHostAreWritten() {
        assertThat(RepositoryName.of("https://Corp.example/m2"))
                .isEqualTo(RepositoryName.of(ADDRESS))
                .isNotEqualTo(RepositoryName.of("https://corp.example/other"));
    }

    private static List<File> configure(Repository... repositories) {
        return new GradleEcosystem().configure(List.of(repositories));
    }
}
