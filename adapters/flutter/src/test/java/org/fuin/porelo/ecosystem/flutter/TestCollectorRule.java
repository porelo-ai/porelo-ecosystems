package org.fuin.porelo.ecosystem.flutter;

import java.net.URI;
import java.util.Map;
import org.fuin.porelo.telemetry.Telemetry;
import org.fuin.porelo.wire.CollectorRule;
import org.jspecify.annotations.Nullable;

/**
 * Porelo's rule for a collector's address, which the tests bring as the program that starts the
 * adapter: without one Porelo's modules hand no address on.
 */
public final class TestCollectorRule implements CollectorRule {

    /** For {@link java.util.ServiceLoader}. */
    public TestCollectorRule() {}

    @Override
    public @Nullable URI collector(Map<String, String> settings) {
        return Telemetry.collector(settings);
    }
}
