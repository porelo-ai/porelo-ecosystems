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
            @Nullable String runnerShell = runnerShell(get(job, "runs-on"));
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
                    Optional<ShellCommand.Shell> kind =
                            ShellCommand.Shell.named(
                                    shell == null
                                            ? runnerShell
                                            : Objects.requireNonNullElse(scalar(shell), ""));
                    if (kind.isPresent()) {
                        ShellCommand reader =
                                new ShellCommand(
                                        ShellCommand.directory(scalar(written), ""), kind.get());
                        step(file, source, run, reader, checkoutAt);
                    }
                }
            }
        }
    }

    // The lines of a step's script, each file placed at the line of the word that names it.
    private void step(
            String file,
            YamlText source,
            ScalarNode run,
            ShellCommand shell,
            @Nullable String checkoutAt) {
        int[] at = source.lines(run);
        String[] lines = run.getValue().split("\n", -1);
        int[] starts = new int[lines.length];
        for (int k = 1; k < lines.length; k++) {
            starts[k] = starts[k - 1] + lines[k - 1].length() + 1;
        }
        StringBuilder current = new StringBuilder();
        // Where each line joined into the current one starts, in it and in the value.
        List<int[]> joined = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String text = shell.withoutComment(lines[i]);
            joined.add(new int[] {current.length(), starts[i]});
            // A line ending in the shell's escape is joined with the next, as the shell does.
            if (shell.continues(text) && i + 1 < lines.length) {
                current.append(text, 0, text.length() - 1).append(' ');
                continue;
            }
            current.append(text);
            Place place = new Place(file, at[joined.get(0)[1]], Origin.CHECKOUT);
            Optional<ShellCommand.Named> named = shell.settingsFile(current.toString());
            Optional<String> path =
                    named.flatMap(n -> inCheckout(n.file(), checkoutAt))
                            .flatMap(p -> OwnSettings.inside(checkout, p));
            if (named.isPresent()) {
                place = new Place(file, at[offset(joined, named.get().at())], Origin.CHECKOUT);
            }
            current.setLength(0);
            joined.clear();
            // A heredoc's lines are its input, no commands.
            for (ShellCommand.Heredoc heredoc : shell.heredocs()) {
                while (++i < lines.length && !heredoc.endsAt(lines[i])) {
                    // the heredoc's input
                }
            }
            if (shell.tooDeep()) {
                notes.add(
                        Unplaced.failure(
                                "a command here is nested too deep to read"
                                        + OwnSettings.NOT_FOLLOWED,
                                place));
            }
            if (path.isEmpty()) {
                continue;
            }
            if (taken == null) {
                taken = Answers.rule(OwnSettings.KEY, path.get(), place, WORKFLOW_NOTE);
            } else if (!taken.value().equals(path.get()) && beside.add(path.get())) {
                notes.add(
                        Unplaced.remark(
                                "the build here passes "
                                        + path.get()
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

    // The shell GitHub runs a step with no shell set in: pwsh on a Windows runner, bash on any
    // other (null); empty, a shell no script is read with, where the labels are not written out.
    private static @Nullable String runnerShell(@Nullable Node runsOn) {
        List<Node> labels =
                runsOn instanceof SequenceNode list
                        ? list.getValue()
                        : runsOn instanceof MappingNode
                                ? sequence(get(runsOn, "labels"))
                                : runsOn == null ? List.of() : List.of(runsOn);
        if (runsOn != null && labels.isEmpty()) {
            return "";
        }
        boolean windows = false;
        for (Node label : labels) {
            @Nullable String name = scalar(label);
            if (name == null || name.contains("${{")) {
                return "";
            }
            windows |= name.toLowerCase(Locale.ROOT).startsWith("windows");
        }
        return windows ? "pwsh" : null;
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

    // Where in the value a place in a logical line stands, by the lines joined into it.
    private static int offset(List<int[]> joined, int at) {
        int[] line = joined.get(0);
        for (int[] each : joined) {
            if (each[0] <= at) {
                line = each;
            }
        }
        return line[1] + Math.max(0, at - line[0]);
    }
}
