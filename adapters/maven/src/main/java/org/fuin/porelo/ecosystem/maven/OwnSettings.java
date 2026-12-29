package org.fuin.porelo.ecosystem.maven;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.fuin.porelo.ecosystem.shared.Workflows;

/**
 * A settings file inside the checkout that the checkout's own build uses: named by {@code -s} in
 * {@code .mvn/maven.config}, or passed with {@code -s} to Maven in a step of a workflow of the
 * checkout, read with the step's shell from the directory it runs in and the path the checkout lies
 * at. A command naming it reads it alone; a build without {@code -s} reads the settings file
 * generated for the task, which reaches the same repositories through the broker.
 */
final class OwnSettings {
    static final String KEY = "extension.ownSettings";
    private static final String CONFIG_NOTE =
            "every build reads the settings file checked in here, and its hosts are opened";
    static final String NOT_FOLLOWED =
            ", so a settings file it may name is not followed and the hosts it names are not opened";

    private OwnSettings() {}

    /**
     * What the checkout says of its own settings file.
     *
     * @param finding the checked-in settings file the build uses, empty when it uses none
     * @param notes the workflows not followed, and the settings files named beside the one taken
     */
    record Answer(Optional<Finding> finding, List<Unplaced> notes) {}

    /**
     * The checked-in settings file the build uses, as a finding Porelo passes back to {@code
     * Configure} in the {@code extensions.maven} block.
     *
     * @param checkout the checkout, absolute
     * @param options what {@code .mvn/maven.config} says
     * @return the finding, and what was not followed
     */
    static Answer of(Path checkout, MavenOptions options) {
        String named = options.settings();
        if (named != null) {
            // Maven reads only the file the config names; a workflow's own -s does not apply then.
            return new Answer(
                    inside(checkout, named)
                            .map(
                                    path ->
                                            Answers.rule(
                                                    KEY,
                                                    path,
                                                    options.settingsPlace(),
                                                    CONFIG_NOTE)),
                    List.of());
        }
        WorkflowSteps reading = new WorkflowSteps(checkout);
        List<Path> workflows;
        try {
            workflows = Workflows.files(checkout);
        } catch (IOException e) {
            return new Answer(
                    Optional.empty(),
                    List.of(
                            notRead(
                                    "this directory cannot be read" + NOT_FOLLOWED,
                                    Workflows.FOLDER)));
        }
        for (Path workflow : workflows) {
            String file = checkout.relativize(workflow).toString();
            if (!Workflows.inCheckout(checkout, workflow)) {
                reading.note(
                        notRead(
                                "this workflow lies outside the checkout, by a link" + NOT_FOLLOWED,
                                file));
            } else {
                reading.workflow(file, workflow);
            }
        }
        return new Answer(Optional.ofNullable(reading.taken()), reading.notes());
    }

    static Unplaced notRead(String why, String file) {
        return Unplaced.failure(why, new Place(file, 0, Origin.CHECKOUT));
    }

    /**
     * A path as the extension block may hold it: relative, inside the checkout, with no step out.
     *
     * @param path the path as written
     * @return whether it stays inside the checkout
     */
    static boolean staysInside(String path) {
        if (path.isEmpty() || path.startsWith("/") || path.contains("\\") || path.contains("\0")) {
            return false;
        }
        Path relative = Path.of(path).normalize();
        return !relative.toString().isEmpty() && !relative.startsWith("..");
    }

    static Optional<String> inside(Path checkout, String written) {
        if (!staysInside(written)) {
            return Optional.empty();
        }
        Path file = checkout.resolve(written).normalize();
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            // A link may lead out of the checkout, and the file it leads to is not the checkout's.
            Path realCheckout = checkout.toRealPath();
            if (!file.toRealPath().startsWith(realCheckout)) {
                return Optional.empty();
            }
        } catch (IOException e) {
            return Optional.empty();
        }
        return Optional.of(checkout.relativize(file).toString());
    }
}
