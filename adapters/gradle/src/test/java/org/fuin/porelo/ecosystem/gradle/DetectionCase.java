package org.fuin.porelo.ecosystem.gradle;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

/** What each test of a detection starts from: an empty checkout and an empty home. */
abstract class DetectionCase {
    @TempDir Path root;
    Fixture f;

    @BeforeEach
    void anEmptyCheckout() throws IOException {
        f = new Fixture(root);
    }
}
