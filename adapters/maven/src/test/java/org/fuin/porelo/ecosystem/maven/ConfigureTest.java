package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.Extension;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a task's Maven cannot reach what the broker serves it. */
class ConfigureTest extends DetectionCase {
    @Test
    void noRepositoryNeedsNoFile() {
        assertThat(new MavenEcosystem().configure(List.of()))
                .as("the person's task keeps Maven's defaults")
                .isEmpty();
    }

    @Test
    void aNameOrUrlCannotBreakTheFile() {
        File file =
                new MavenEcosystem()
                        .configure(List.of(new Repository("a&b", "http://127.0.0.1:9420/a?x=<y>")))
                        .get(0);

        assertThat(file.path()).isEqualTo(".m2/settings.xml");
        assertThat(file.ownerOnly()).as("it holds no credential").isFalse();
        assertThat(file.content())
                .as("written as text, not as markup")
                .contains("<id>a&amp;b</id>")
                .contains("?x=&lt;y&gt;");
    }

    private static final Repository INHOUSE =
            new Repository("inhouse", "http://127.0.0.1:9420/inhouse/");

    private static String settingsFor(Map<String, Object> extension) {
        return new MavenEcosystem()
                .configure(List.of(INHOUSE), new Extension(extension))
                .get(0)
                .content();
    }

    /**
     * Harm prevented: a repository the person's mirror takes is sent past it, where the egress
     * refuses it.
     */
    @Test
    void aMirrorOfEveryRepositoryTakesEveryRepositoryToTheBroker() {
        String settings = settingsFor(Map.of("mirrorOf", Map.of("inhouse", "*")));

        assertThat(settings)
                .as("Maven's own Central goes to the broker too")
                .contains("<mirrorOf>*</mirrorOf>")
                .doesNotContain("<mirrorOf>inhouse</mirrorOf>");
    }

    @Test
    void withoutTheExtensionARepositoryTakesOnlyItself() {
        assertThat(
                        new MavenEcosystem()
                                .configure(List.of(INHOUSE), Extension.NONE)
                                .get(0)
                                .content())
                .contains("<mirrorOf>inhouse</mirrorOf>");
    }

    /** Harm prevented: a block Porelo passes unread changes the task's settings unchecked. */
    @ParameterizedTest
    @ValueSource(strings = {"notAMap", "badPattern", "unknownName", "unknownKey"})
    void aBlockThatDoesNotFitIsRefusedNamingItsKeyButNotItsValue(String which) {
        Map<String, Object> block =
                switch (which) {
                    case "notAMap" -> Map.of("mirrorOf", "s3cr3t");
                    case "badPattern" -> Map.of("mirrorOf", Map.of("inhouse", "s3cr3t;x"));
                    case "unknownName" -> Map.of("mirrorOf", Map.of("other", "s3cr3t"));
                    default -> Map.of("s3cr3tKey", "s3cr3t");
                };

        assertThatThrownBy(() -> settingsFor(block))
                .as("refused as unreadable")
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e -> {
                            assertThat(e.reason()).isEqualTo(EcosystemRefused.Reason.UNREADABLE);
                            assertThat(e.detail()).as("names the key").contains("extensions.maven");
                            assertThat(e.detail().replace("s3cr3tKey", ""))
                                    .as("never a value")
                                    .doesNotContain("s3cr3t");
                        });
    }
}
