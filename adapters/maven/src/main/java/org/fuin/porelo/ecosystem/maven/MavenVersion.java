package org.fuin.porelo.ecosystem.maven;

import static org.fuin.porelo.ecosystem.maven.PluginSettings.ENFORCER;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.configurations;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.location;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.pinsTheCompiler;
import static org.fuin.porelo.ecosystem.maven.PluginSettings.rule;

import org.apache.maven.model.Model;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/**
 * The Maven version a build asks for: the wrapper's first, then the enforcer's rule, then the
 * prerequisites; and the image's Maven when no wrapper runs the build.
 */
final class MavenVersion {
    private @Nullable Finding maven;
    private boolean compilerUnpinned;

    /**
     * @param wrapped the version the wrapper fetches, which goes before any pom's; null when it
     *     names none
     */
    MavenVersion(@Nullable Finding wrapped) {
        this.maven = wrapped;
    }

    void read(Model model, Places places) {
        compilerUnpinned |= !pinsTheCompiler(model);
        if (maven != null) {
            return;
        }
        for (Xpp3Dom configuration : configurations(model, ENFORCER)) {
            Xpp3Dom version = rule(configuration, "requireMavenVersion");
            if (version != null && version.getValue() != null) {
                maven =
                        Answers.tool(
                                "maven.version",
                                version.getValue(),
                                places.of(location(version)),
                                "the range the enforcer's rule asks for");
                return;
            }
        }
        if (model.getPrerequisites() != null && model.getPrerequisites().getMaven() != null) {
            maven =
                    Answers.tool(
                            "maven.version",
                            model.getPrerequisites().getMaven(),
                            places.of(model.getPrerequisites().getLocation("maven")),
                            "the lowest the pom's prerequisites name");
        }
    }

    /**
     * The Maven version asked for, always one.
     *
     * @param unreadAt where the first pom that went unread stands, or where nothing is asked
     * @param everyPomRead whether every pom and parent was read
     */
    Finding asked(Place unreadAt, boolean everyPomRead) {
        return maven != null
                ? maven
                : Answers.tool(
                        "maven.version",
                        "",
                        unreadAt,
                        everyPomRead
                                ? "no version is asked for, so any Maven serves"
                                : "no pom read asks for a version, and one that went"
                                        + " unread may");
    }

    /** The image's Maven, beside the version asked, for a build no wrapper runs. */
    Finding imagePackage(Finding asked) {
        return PackageBeside.of(
                asked,
                "maven",
                false,
                "no wrapper runs the build, so the image's Maven does"
                        + (asked.value().isEmpty()
                                ? ""
                                : ", which may not be the " + asked.value() + " asked for")
                        + (compilerUnpinned
                                ? "; a pom pins no maven-compiler-plugin, so that"
                                        + " Maven's default compiles, and an old one"
                                        + " can refuse the JDK"
                                : ""));
    }
}
