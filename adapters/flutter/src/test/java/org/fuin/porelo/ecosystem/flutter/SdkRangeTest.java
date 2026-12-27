package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: an SDK is installed that pub then refuses, or none though one would do. */
class SdkRangeTest {
    @ParameterizedTest
    @CsvSource({
        "^3.4.0, 3.99.0, true",
        "^3.4.0, 4.0.0, false",
        "^0.4.0, 0.5.0, false",
        ">=2.18.0 <4.0.0, 3.14.4, true",
        ">=2.18.0<4.0.0, 2.17.0, false",
        ">3.1.0, 3.1.0, false",
        "3.24.0, 3.24.0, true",
        "3.24.0, 3.24.1, false",
        ">=3.8.0-0 <4.0.0, 3.8.0, true",
        "any, 1.0.0, true",
        "^2.3.4+4, 2.4.0, true",
        ">=2.0.0+1 <2.4.0+2, 2.4.0, true",
    })
    void allows(String range, String version, boolean allowed) {
        SdkRange read = SdkRange.parse(range).orElseThrow();
        assertThat(read.allows(SdkVersion.of(version).orElseThrow()))
                .as("%s allows %s", range, version)
                .isEqualTo(allowed);
        assertThat(SdkRange.parse(read.toString())).as("read back").contains(read);
    }

    @ParameterizedTest
    @CsvSource({"'>=2.12.0 <3.0.0', true", "'>=2.10.0 <3.0.0', false", "'>=2.12.0 <2.19.0', false"})
    void aNullSafePackageBelow3RunsOnDart3(String range, boolean allowed) {
        SdkRange read = SdkRange.parse(range).orElseThrow().asDart3ReadsIt();
        assertThat(read.allows(new SdkVersion(3, 14, 4)))
                .as("%s on Dart 3", range)
                .isEqualTo(allowed);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "latest", "3.x", ">=3"})
    void whatIsNoConstraintIsNotRead(String text) {
        assertThat(SdkRange.parse(text)).as("no constraint").isEmpty();
    }
}
