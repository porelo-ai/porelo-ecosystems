package org.fuin.porelo.ecosystem.maven;

import static org.fuin.porelo.ecosystem.shared.YamlText.entries;
import static org.fuin.porelo.ecosystem.shared.YamlText.get;
import static org.fuin.porelo.ecosystem.shared.YamlText.scalar;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

/**
 * What a checkout's workflows say of its own settings file: each step that runs Maven with {@code
 * -s}, read with the step's shell from the directory it runs in, gathered in the order the
 * workflows are read.
 */
final class WorkflowSteps {
    private static final Pattern OWN_REPOSITORY =
            Pattern.compile("\\$\\{\\{\\s*github\\.repository\\s*\\}\\}");
    private static final Pattern SETTINGS_OPTION = Pattern.compile("\\s(-s|--settings)");
    // How the labels GitHub gives its runners by their system start.
    private static final List<String> POSIX_SYSTEMS = List.of("ubuntu", "linux", "macos");
    private static final String WORKFLOW_NOTE =
            "the workflow's build reads the settings file checked in here, and its hosts are"
                    + " opened; a build without -s reaches the same repositories through the"
                    + " settings file Porelo generates for the task";

    private final Path checkout;
    private final List<Unplaced> notes = new ArrayList<>();
    private final Set<String> beside = new HashSet<>();
    private @Nullable Finding taken;

    WorkflowSteps(Path checkout) {
        this.checkout = checkout;
    }

    void workflow(String file, Path workflow) {
        Optional<String> text = BoundedFile.text(workflow, BoundedFile.BY_HAND);
        if (text.isEmpty()) {
            notes.add(
                    OwnSettings.notRead(
                            "this workflow is too large or cannot be read"
                                    + OwnSettings.NOT_FOLLOWED,
                            file));
            return;
        }
        YamlText source;
        try {
            source = YamlText.parse(text.get());
        } catch (IOException e) {
            notes.add(
                    OwnSettings.notRead(
                            "this workflow is no YAML GitHub reads" + OwnSettings.NOT_FOLLOWED,
                            file));
            return;
        }
        @Nullable Node root = source.root();
        // As GitHub reads it: a job's default replaces the workflow's, a step's own replaces
        // both, and each is relative to where the job's steps start.
        @Nullable Node workflowDefault = defaultDirectory(root);
        @Nullable Node workflowShell = defaultShell(root);
        Set<Node> read = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Node job : entries(get(root, "jobs")).values()) {
            @Nullable Node jobDefault = defaultDirectory(job);
            @Nullable Node jobShell = defaultShell(job);
            if (!(get(job, "steps") instanceof SequenceNode steps)) {
                continue;
            }
            List<ShellCommand.Shell> runnerShells = runnerShells(get(job, "runs-on"));
            // Where the checkout lies under where the steps start; null where not known.
            @Nullable String checkoutAt = "";
            boolean checkedOut = false;
            for (Node step : steps.getValue()) {
                if (ownCheckout(step)) {
                    // A later checkout at a ref of its own holds another commit's files.
                    checkoutAt =
                            checkedOut && get(step, "with", "ref") != null
                                    ? null
                                    : ShellCommand.directory(scalar(get(step, "with", "path")), "");
                    checkedOut = true;
                }
                // A script an alias names again is the same script, read once.
                if (get(step, "run") instanceof ScalarNode run && read.add(run)) {
                    @Nullable Node own = get(step, "working-directory");
                    @Nullable Node written =
                            own != null ? own : jobDefault != null ? jobDefault : workflowDefault;
                    @Nullable Node shell = first(get(step, "shell"), jobShell, workflowShell);
                    List<ShellCommand.Shell> kinds =
                            shell == null
                                    ? runnerShells
                                    : ShellCommand.Shell.named(
                                                    Objects.requireNonNullElse(scalar(shell), ""))
                                            .stream()
                                            .toList();
                    @Nullable String directory = ShellCommand.directory(scalar(written), "");
                    @Nullable String checkoutHere = checkoutAt;
                    List<Script> readings =
                            kinds.stream()
                                    .map(
                                            kind ->
                                                    script(
                                                            run.getValue(),
                                                            new ShellCommand(directory, kind),
                                                            checkoutHere))
                                    .toList();
                    step(file, source.lines(run), readings);
                }
            }
        }
    }

    // What one shell reads in a step's script: the files of the checkout it passes to Maven and the
    // commands nested too deep, each with its place in the script, and where the reading ended
    // before a command that may pass one; -1 where it did not.
    private record Script(
            List<String> files, List<Integer> places, List<Integer> deep, int unread) {}

    private Script script(String script, ShellCommand shell, @Nullable String checkoutAt) {
        Script read = new Script(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), -1);
        int start = 0;
        while (start < script.length()) {
            ShellCommand.Line line = shell.line(script, start);
            if (line.unclosed()) {
                return mayNameSettings(script, start)
                        ? new Script(read.files(), read.places(), read.deep(), start)
                        : read;
            }
            if (shell.tooDeep()) {
                read.deep().add(line.named().isEmpty() ? start : line.named().get(0).at());
            }
            for (ShellCommand.Named named : line.named()) {
                inCheckout(named.file(), checkoutAt)
                        .flatMap(path -> OwnSettings.inside(checkout, path))
                        .ifPresent(
                                path -> {
                                    read.files().add(path);
                                    read.places().add(named.at());
                                });
            }
            start = line.end();
        }
        return read;
    }

    // Takes in what a step's script says, each file at the line of the word that names it.
    private void step(String file, int[] at, List<Script> readings) {
        if (readings.isEmpty()) {
            return;
        }
        Script script = readings.get(0);
        boolean differs =
                readings.stream()
                        .anyMatch(r -> !r.files().equals(script.files()) || r.unread() >= 0);
        if (readings.size() > 1 && differs) {
            notes.add(
                    Unplaced.remark(
                            "bash and PowerShell read this step's script differently, and no label"
                                    + " of its runner names a system, so the step is not read"
                                    + OwnSettings.NOT_FOLLOWED,
                            new Place(file, at[0], Origin.CHECKOUT)));
            return;
        }
        for (int deep : script.deep()) {
            notes.add(
                    Unplaced.failure(
                            "a command here is nested too deep to read" + OwnSettings.NOT_FOLLOWED,
                            new Place(file, at[deep], Origin.CHECKOUT)));
        }
        for (int k = 0; k < script.files().size(); k++) {
            take(
                    script.files().get(k),
                    new Place(file, at[script.places().get(k)], Origin.CHECKOUT));
        }
        if (script.unread() >= 0) {
            notes.add(
                    Unplaced.remark(
                            "a quote opened here is never closed, so the step is not read from"
                                    + " here on"
                                    + OwnSettings.NOT_FOLLOWED,
                            new Place(file, at[script.unread()], Origin.CHECKOUT)));
        }
    }

    // Whether what is left of a script may run Maven with a settings file, so a person wants to
    // hear that it is not read.
    private static boolean mayNameSettings(String script, int from) {
        int maven = script.indexOf("mvn", from);
        return maven >= 0 && SETTINGS_OPTION.matcher(script).find(maven);
    }

    private void take(String path, Place place) {
        if (taken == null) {
            taken = Answers.rule(OwnSettings.KEY, path, place, WORKFLOW_NOTE);
        } else if (!taken.value().equals(path) && beside.add(path)) {
            notes.add(
                    Unplaced.remark(
                            "the build here passes "
                                    + path
                                    + " to Maven, beside "
                                    + taken.value()
                                    + " at "
                                    + taken.file()
                                    + ":"
                                    + taken.line()
                                    + ", which is the one taken",
                            place));
        }
    }

    /** Adds a note, after the ones the workflows read so far left. */
    void note(Unplaced note) {
        notes.add(note);
    }

    /** The workflows not followed, and the settings files named beside the one taken, in order. */
    List<Unplaced> notes() {
        return List.copyOf(notes);
    }

    /** The settings file taken, or null when no step names one inside the checkout. */
    @Nullable Finding taken() {
        return taken;
    }

    // The working directory under defaults.run.
    private static @Nullable Node defaultDirectory(@Nullable Node node) {
        return get(node, "defaults", "run", "working-directory");
    }

    // The shell under defaults.run.
    private static @Nullable Node defaultShell(@Nullable Node node) {
        return get(node, "defaults", "run", "shell");
    }

    private static @Nullable Node first(@Nullable Node... nodes) {
        for (@Nullable Node node : nodes) {
            if (node != null) {
                return node;
            }
        }
        return null;
    }

    // The shells GitHub may run a step with no shell set in: pwsh on a Windows runner, bash on any
    // other, either where no label names the system; none where the labels are not written out.
    private static List<ShellCommand.Shell> runnerShells(@Nullable Node runsOn) {
        List<Node> labels =
                runsOn instanceof SequenceNode list
                        ? list.getValue()
                        : runsOn instanceof MappingNode
                                ? sequence(get(runsOn, "labels"))
                                : runsOn == null ? List.of() : List.of(runsOn);
        if (runsOn == null) {
            return List.of(ShellCommand.Shell.POSIX);
        }
        if (labels.isEmpty()) {
            return List.of();
        }
        boolean windows = false;
        boolean posix = false;
        for (Node label : labels) {
            @Nullable String name = scalar(label);
            if (name == null || name.contains("${{")) {
                return List.of();
            }
            String system = name.toLowerCase(Locale.ROOT);
            windows |= system.startsWith("windows");
            posix |= POSIX_SYSTEMS.stream().anyMatch(system::startsWith);
        }
        if (windows) {
            return List.of(ShellCommand.Shell.POWERSHELL);
        }
        return posix
                ? List.of(ShellCommand.Shell.POSIX)
                : List.of(ShellCommand.Shell.POSIX, ShellCommand.Shell.POWERSHELL);
    }

    private static List<Node> sequence(@Nullable Node node) {
        return node instanceof SequenceNode list
                ? list.getValue()
                : node == null ? List.of() : List.of(node);
    }

    // A step that checks out the workflow's own repository, which moves where its files lie.
    private static boolean ownCheckout(Node step) {
        @Nullable String uses = scalar(get(step, "uses"));
        if (uses == null || !uses.toLowerCase(Locale.ROOT).startsWith("actions/checkout@")) {
            return false;
        }
        @Nullable Node repository = get(step, "with", "repository");
        return repository == null
                || OWN_REPOSITORY
                        .matcher(Objects.requireNonNullElse(scalar(repository), ""))
                        .matches();
    }

    // A file named from where the steps start, as a path of the checkout lying at checkoutAt.
    private static Optional<String> inCheckout(String file, @Nullable String checkoutAt) {
        if (checkoutAt == null || !OwnSettings.staysInside(file)) {
            return Optional.empty();
        }
        String normal = Path.of(file).normalize().toString();
        if (checkoutAt.isEmpty()) {
            return Optional.of(normal);
        }
        return normal.startsWith(checkoutAt + "/")
                ? Optional.of(normal.substring(checkoutAt.length() + 1))
                : Optional.empty();
    }
}
