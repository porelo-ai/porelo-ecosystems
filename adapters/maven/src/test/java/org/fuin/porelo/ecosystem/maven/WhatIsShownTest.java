package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;
import static org.fuin.porelo.ecosystem.maven.Fixture.repository;

import java.io.IOException;
import org.junit.jupiter.api.Test;

/** Harm prevented: a URL is shown other than as it is written. */
class WhatIsShownTest extends UnusualCheckoutCase {
    @Test
    void aUrlKeepsItsEncoding() throws IOException {
        f.pom(
                "pom.xml",
                project("child", repository("r", "https://a.example.org/%E2%80%AE/a%2Fb")));

        assertThat(host(f.answer(), "a.example.org").url())
                .as("the URL as written, not as decoded")
                .isEqualTo("https://a.example.org/%E2%80%AE/a%2Fb");
    }
}
