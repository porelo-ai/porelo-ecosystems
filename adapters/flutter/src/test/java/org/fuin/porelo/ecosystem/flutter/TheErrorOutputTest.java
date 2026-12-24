package org.fuin.porelo.ecosystem.flutter;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a real fault is overlooked among lines that report none. */
@Timeout(60)
class TheErrorOutputTest {
    @TempDir Path root;

    @Test
    void aDetectWithNothingWrongWritesNoErrorOutput() throws IOException {
        QuietDetect.writesNoErrorOutput(TheCallersTraceTest.launcher(root), root);
    }
}
