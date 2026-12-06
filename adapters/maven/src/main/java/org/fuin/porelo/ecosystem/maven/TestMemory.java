package org.fuin.porelo.ecosystem.maven;

import static org.fuin.porelo.ecosystem.maven.PluginSettings.TEST_RUNNERS;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.configurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.location;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.propertyPlace;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.maven.model.Model;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/** The heap the build's tests run with, the highest any module asks. */
final class TestMemory {
    static final Pattern HEAP = Pattern.compile("-Xmx(\\d+)([kKmMgG]?)");

    private @Nullable Finding testMemory;
    private long highestTestMemory;

    void read(Model model, Places places) {
        for (String runner : TEST_RUNNERS) {
            for (Xpp3Dom configuration : configurations(model, runner)) {
                Xpp3Dom line = configuration.getChild("argLine");
                if (line != null && line.getValue() != null) {
                    takeTestMemory(line.getValue(), places.of(location(line)));
                }
            }
        }
        String property = model.getProperties().getProperty("argLine");
        if (property != null) {
            takeTestMemory(property, propertyPlace(model, "argLine", places));
        }
    }

    /** The highest heap asked, or null when no module asks one. */
    @Nullable Finding finding() {
        return testMemory;
    }

    private void takeTestMemory(String line, Place place) {
        Matcher heap = HEAP.matcher(line);
        if (heap.find()) {
            long bytes = bytes(heap.group(1), heap.group(2));
            if (bytes > highestTestMemory) {
                highestTestMemory = bytes;
                testMemory =
                        Answers.rule(
                                "memory.tests",
                                heap.group(1) + heap.group(2),
                                place,
                                "the heap the tests run with");
            }
        }
    }

    private static long bytes(String amount, String unit) {
        long value = Long.parseLong(amount);
        return switch (unit.toLowerCase(Locale.ROOT)) {
            case "k" -> value << 10;
            case "m" -> value << 20;
            case "g" -> value << 30;
            default -> value;
        };
    }
}
