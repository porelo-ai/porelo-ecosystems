package org.fuin.porelo.ecosystem.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a build stops before Gradle starts, on a host nobody named. */
class WrapperJarTest extends DetectionCase {
    @Test
    void aJarTheCheckoutLacksIsFetchedByGradlewItself() throws IOException {
        f.write(
                        "gradlew",
                        """
                        #!/bin/sh
                        # curl https://comment.example/w.jar
                        echo https://echoed.example/
                        if ! curl -s -o "$APP_HOME/w.jar" "https://one.example/$COMMIT/w.jar"; then
                            wget -O w.jar \\
                                https://two.example/w.jar
                        fi
                        """)
                .write("settings.gradle", "includeBuild 'inner'\nincludeBuild 'whole'")
                .write("inner/gradlew", "curl -o w.jar http://three.example:8080/w.jar")
                .write("whole/gradlew", "curl -o w.jar https://unasked.example/w.jar")
                .write("whole/gradle/wrapper/gradle-wrapper.jar", "");

        assertThat(f.values("host."))
                .as("each build's own, and none where the jar is there")
                .containsExactlyInAnyOrder("one.example", "two.example", "three.example");
        assertThat(f.only("host.two.example").line()).as("the address's own line").isEqualTo(6);
        assertThat(f.only("host.two.example").file()).as("its file").endsWith("gradlew");
        assertThat(f.detect().unplaced()).as("everything was read").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "curl -o w.jar \"https://$HOST/w.jar\"",
                "curl -o w.jar https://repo.${NAME}.example/w.jar",
                "# curl -o w.jar https://one.example/w.jar",
                "echo https://one.example/\n# see https://two.example/",
                ""
            })
    void aMissingJarWithNoAddressReadIsSaidAndNoHostGuessed(String gradlew) throws IOException {
        f.write("build.gradle", "").write("gradlew", gradlew);

        assertThat(f.detect().unplaced())
                .as("one note that the jar is missing")
                .singleElement()
                .extracting(Unplaced::file, Unplaced::note)
                .satisfiesExactly(
                        file -> assertThat((String) file).as("its file").endsWith("gradlew"),
                        note ->
                                assertThat((String) note)
                                        .as("the cause")
                                        .contains("wrapper's jar"));
        assertThat(f.values("host.")).as("no host is guessed").isEmpty();
    }
}
