package org.fuin.porelo.ecosystem.maven;

import static org.fuin.porelo.ecosystem.maven.PluginSettings.SPOTLESS;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.configurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.location;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.managedConfigurations;

import java.util.Objects;
import java.util.Optional;
import org.apache.maven.model.Model;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/** The shfmt Spotless checks shell scripts against, which it runs from the path. */
final class ShfmtUse {
    private final LeftOut leftOut;
    private @Nullable Finding shfmt;

    ShfmtUse(LeftOut leftOut) {
        this.leftOut = leftOut;
    }

    // Spotless runs shfmt from the path and fetches none, so the image needs the exact one.
    void read(Model model, Places places) {
        if (shfmt != null) {
            return;
        }
        Optional<Xpp3Dom> used =
                configurations(model, SPOTLESS).stream()
                        .map(ShfmtUse::shfmtStep)
                        .filter(Objects::nonNull)
                        .findFirst();
        if (used.isPresent()) {
            shfmt = shfmtVersion(used.get(), places);
            return;
        }
        managedConfigurations(model, SPOTLESS).stream()
                .map(ShfmtUse::shfmtStep)
                .filter(Objects::nonNull)
                .map(step -> step.getChild("version"))
                .filter(Objects::nonNull)
                .findFirst()
                .ifPresent(version -> nameManagedShfmt(version, places));
    }

    /** The shfmt a build runs, or null when none runs. */
    @Nullable Finding finding() {
        return shfmt;
    }

    private static @Nullable Xpp3Dom shfmtStep(Xpp3Dom configuration) {
        Xpp3Dom shell = configuration.getChild("shell");
        return shell == null ? null : shell.getChild("shfmt");
    }

    private static Finding shfmtVersion(Xpp3Dom step, Places places) {
        Xpp3Dom version = step.getChild("version");
        String written = version == null ? null : version.getValue();
        if (written == null || written.isBlank()) {
            return Answers.unknown(
                    Finding.Part.TOOLS,
                    "shfmt.version",
                    places.of(location(step)),
                    "Spotless's shfmt step names no version, so the default of Spotless's own"
                            + " release is asked, which is not read");
        }
        Place place = places.of(location(version));
        String plain = written.strip();
        if (plain.contains("${")) {
            return Answers.unknown(
                    Finding.Part.TOOLS,
                    "shfmt.version",
                    place,
                    "Spotless's shfmt version is written as "
                            + plain
                            + ", which nothing read fills in");
        }
        return Answers.tool(
                "shfmt.version",
                plain,
                place,
                "Spotless checks shell scripts against this shfmt, which it runs from the path and"
                        + " does not download");
    }

    // A parent's pin for its children is the checkout's own only when it stands in the checkout.
    private void nameManagedShfmt(Xpp3Dom version, Places places) {
        Place place = places.of(location(version));
        String written = version.getValue();
        if (written != null && place.origin() == Origin.CHECKOUT) {
            leftOut.add(
                    place,
                    "pluginManagement pins shfmt "
                            + written.strip()
                            + " for Spotless, which no pom here runs; a build that runs Spotless's"
                            + " shell step needs exactly that shfmt on the path");
        }
    }
}
