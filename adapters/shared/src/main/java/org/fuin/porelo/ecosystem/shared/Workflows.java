package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

/** The GitHub workflows of a checkout, and what their steps hand to an action. */
public final class Workflows {
    /** Where a checkout keeps them. */
    public static final String FOLDER = ".github/workflows";

    private static final Pattern MATRIX =
            Pattern.compile("\\$\\{\\{\\s*matrix\\.([A-Za-z0-9_-]+)\\s*}}");

    private static final Pattern ONE_LINE = Pattern.compile("\\S[^\\r\\n]*");

    private Workflows() {}

    /**
     * A value a step hands to an action, and where it stands.
     *
     * @param value the value as written
     * @param place its place
     */
    public record Input(String value, Place place) {}

    /**
     * The workflow files: files and links, never a directory named like one.
     *
     * @param checkout the checkout
     * @return them in the order of their names; none when there is no such folder
     * @throws IOException when the folder cannot be read
     */
    public static List<Path> files(Path checkout) throws IOException {
        Path directory = checkout.resolve(FOLDER);
        List<Path> found = new ArrayList<>();
        if (!Files.isDirectory(directory)) {
            return found;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
            for (Path file : files) {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                boolean workflow =
                        Files.isSymbolicLink(file)
                                || Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
                if (workflow && (name.endsWith(".yml") || name.endsWith(".yaml"))) {
                    found.add(file);
                }
            }
        }
        found.sort(null);
        return found;
    }

    /**
     * Whether a file is a regular one whose real place is inside the checkout's.
     *
     * @param checkout the checkout
     * @param file the file
     * @return true when so
     */
    public static boolean inCheckout(Path checkout, Path file) {
        try {
            return Files.isRegularFile(file) && file.toRealPath().startsWith(checkout.toRealPath());
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * What the steps of every workflow hand to one action under one name, plain or by their job's
     * matrix. Any other expression is passed by, and so is a workflow that cannot be read, which
     * {@link #unread} names.
     *
     * @param checkout the checkout
     * @param action the action without its version, such as {@code actions/setup-node}
     * @param input the input's name
     * @return the values, in the order they stand
     */
    public static List<Input> inputs(Path checkout, String action, String input) {
        List<Input> found = new ArrayList<>();
        List<Path> files;
        try {
            files = files(checkout);
        } catch (IOException e) {
            return found;
        }
        for (Path file : files) {
            if (inCheckout(checkout, file)) {
                String name = checkout.relativize(file).toString();
                BoundedFile.text(file, BoundedFile.BY_HAND)
                        .ifPresent(text -> read(name, text, action, input, found));
            }
        }
        return found;
    }

    /**
     * The workflows {@link #inputs} passes by because they cannot be read.
     *
     * @param checkout the checkout
     * @return each with why
     */
    public static List<Unplaced> unread(Path checkout) {
        List<Path> files;
        try {
            files = files(checkout);
        } catch (IOException e) {
            return List.of(notRead(FOLDER, "it cannot be listed"));
        }
        List<Unplaced> found = new ArrayList<>();
        for (Path file : files) {
            if (!inCheckout(checkout, file)) {
                continue;
            }
            String name = checkout.relativize(file).toString();
            Optional<String> text = BoundedFile.text(file, BoundedFile.BY_HAND);
            if (text.isEmpty()) {
                found.add(notRead(name, "it is too large or not readable"));
                continue;
            }
            try {
                YamlText.parse(text.get());
            } catch (IOException e) {
                found.add(notRead(name, String.valueOf(e.getMessage())));
            }
        }
        return found;
    }

    private static Unplaced notRead(String file, String why) {
        return Unplaced.failure(
                "not read, so the versions it sets up are not known: " + why,
                new Place(file, 0, Origin.CHECKOUT));
    }

    private static void read(
            String file, String text, String action, String input, List<Input> found) {
        YamlText source;
        try {
            source = YamlText.parse(text);
        } catch (IOException e) {
            return;
        }
        for (Node job : YamlText.entries(YamlText.get(source.root(), "jobs")).values()) {
            for (Node step : YamlText.items(YamlText.get(job, "steps"))) {
                String uses = YamlText.scalar(YamlText.get(step, "uses"));
                if (uses != null
                        && uses.toLowerCase(Locale.ROOT)
                                .startsWith(action.toLowerCase(Locale.ROOT) + "@")) {
                    take(file, source, job, YamlText.get(step, "with", input), found);
                }
            }
        }
    }

    private static void take(
            String file, YamlText source, Node job, @Nullable Node value, List<Input> found) {
        String written = YamlText.scalar(value);
        if (written == null) {
            return;
        }
        Matcher matrix = MATRIX.matcher(written.strip());
        if (!matrix.matches()) {
            add(file, source, value, found);
            return;
        }
        String name = matrix.group(1);
        YamlText.items(YamlText.get(job, "strategy", "matrix", name))
                .forEach(one -> add(file, source, one, found));
        YamlText.items(YamlText.get(job, "strategy", "matrix", "include"))
                .forEach(one -> add(file, source, YamlText.get(one, name), found));
    }

    // As written: a version such as 3.10 is text here, whatever YAML makes of it.
    private static void add(String file, YamlText source, @Nullable Node value, List<Input> found) {
        if (!(value instanceof ScalarNode scalar)
                || scalar.getTag().equals(Tag.NULL)
                || scalar.getValue().contains("${{")) {
            return;
        }
        int[] lines = source.lines(scalar);
        Matcher each = ONE_LINE.matcher(scalar.getValue());
        while (each.find()) {
            found.add(
                    new Input(
                            each.group().strip(),
                            new Place(file, lines[each.start()], Origin.CHECKOUT)));
        }
    }
}
