package org.fuin.porelo.ecosystem.flutter;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;

/**
 * The Dart packages a contributor's first command resolves: the root with its pub workspace or its
 * melos packages and their examples, or, where nothing lists any, every package found.
 */
final class Packages {
    private static final String PUBSPEC = "pubspec.yaml";
    private static final String OVERRIDES = "pubspec_overrides.yaml";
    private static final int DEEPEST = 7;
    private static final int MOST_DIRECTORIES = 20_000;
    // Holds what a build wrote or fetched, unless a package there is listed.
    private static final Set<String> NOT_SEARCHED =
            Set.of("build", "node_modules", "target", "ephemeral", "Pods");
    private static final Pattern WILDCARD = Pattern.compile("[*?\\[{\\\\]");

    /** A dependency by its name's node, with where it comes from and the file that says so. */
    record Dependency(ScalarNode name, Node source, Path file) {}

    /** A package's directory, its pubspec and what its overrides file holds, if there is one. */
    record Member(Path directory, Path pubspec, Node content, @Nullable Node overrides) {
        /** What it depends on in any way. */
        List<Dependency> dependencies() {
            List<Dependency> all = new ArrayList<>(section("dependencies", content, pubspec));
            all.addAll(section("dev_dependencies", content, pubspec));
            all.addAll(overridden());
            return all;
        }

        /** What it overrides, for its whole workspace. */
        List<Dependency> overridden() {
            String name = "dependency_overrides";
            // Pub reads the overrides of the one file or the other, never both.
            return YamlText.get(overrides, name) == null
                    ? section(name, content, pubspec)
                    : section(name, overrides, directory.resolve(OVERRIDES));
        }

        private static List<Dependency> section(String name, @Nullable Node in, Path file) {
            return YamlText.entries(YamlText.get(in, name)).entrySet().stream()
                    .map(one -> new Dependency(one.getKey(), one.getValue(), file))
                    .toList();
        }
    }

    /**
     * The package whose lock file and settings count for a member: its workspace's root, if any.
     *
     * @param members all of the checkout's by their folder
     */
    static Member resolvedAt(Member member, Map<Path, Member> members) {
        if (isInWorkspace(member)) {
            for (Path up = member.directory().getParent(); up != null; up = up.getParent()) {
                Member one = members.get(up);
                if (one != null
                        && YamlText.get(one.content(), "workspace") != null
                        && !isInWorkspace(one)) {
                    return one;
                }
            }
        }
        return member;
    }

    private static boolean isInWorkspace(Member member) {
        return "workspace".equals(YamlText.scalar(YamlText.get(member.content(), "resolution")));
    }

    /** What could not be read, at the line that names it, or 0 for a folder. */
    record Unread(Path file, int line, String why) {}

    /**
     * What was read.
     *
     * @param members the packages
     * @param unread the pubspecs that could not be read
     * @param missed what else could not be, so a package may be missing
     * @param cut whether the checkout holds more than is looked through
     */
    record Answer(List<Member> members, List<Unread> unread, List<Unread> missed, boolean cut) {}

    private final Path root;
    private final Map<Path, Member> members = new TreeMap<>();
    private final Deque<Path> open = new ArrayDeque<>();
    private final List<Unread> unread = new ArrayList<>();
    private final List<Unread> missed = new ArrayList<>();
    private int directories;

    private Packages(Path root) {
        this.root = root;
    }

    static Answer of(Path root) throws IOException {
        return new Packages(root).read();
    }

    private Answer read() throws IOException {
        boolean rootIsPackage = isPackage(root);
        if (rootIsPackage) {
            open.add(root);
        } else {
            melos(null);
        }
        follow();
        if (!rootIsPackage && members.isEmpty()) {
            for (Path directory : search(root, DEEPEST, NOT_SEARCHED)) {
                add(directory);
            }
        }
        return new Answer(
                List.copyOf(members.values()), unread, missed, directories > MOST_DIRECTORIES);
    }

    // What is listed, and what those list in turn.
    private void follow() throws IOException {
        while (!open.isEmpty()) {
            Path directory = open.remove();
            Member member = members.containsKey(directory) ? null : add(directory);
            if (member == null) {
                continue;
            }
            // Pub resolves a package's own example beside it.
            Path example = directory.resolve("example");
            if (isPackage(example)) {
                open.add(example);
            }
            Node workspace = YamlText.get(member.content(), "workspace");
            listed(directory, member.pubspec(), workspace, List.of());
            if (directory.equals(root)) {
                melos(member.content());
            }
        }
    }

    // Its file, or since version 7 its part of the root's pubspec.
    private void melos(@Nullable Node rootPubspec) throws IOException {
        Path file = root.resolve("melos.yaml");
        boolean ownFile = Files.isRegularFile(file);
        Node melos = ownFile ? yaml(file, missed) : YamlText.get(rootPubspec, "melos");
        List<PathMatcher> ignored = new ArrayList<>();
        for (Node item : YamlText.items(YamlText.get(melos, "ignore"))) {
            glob(item).flatMap(Packages::matcher).ifPresent(ignored::add);
        }
        Node packages = YamlText.get(melos, "packages");
        listed(root, ownFile ? file : root.resolve(PUBSPEC), packages, ignored);
    }

    private void listed(Path base, Path file, @Nullable Node list, List<PathMatcher> ignored)
            throws IOException {
        for (Node item : YamlText.items(list)) {
            String glob = glob(item).orElse(null);
            if (glob == null) {
                continue;
            }
            List<Path> found;
            if (WILDCARD.matcher(glob).find()) {
                found = matching(base, glob);
            } else {
                Path named = named(base, glob);
                found = named == null ? List.of() : List.of(named);
                if (named == null) {
                    missed.add(
                            new Unread(
                                    file,
                                    YamlText.line(item),
                                    "the package listed here has no pubspec.yaml in the checkout"));
                }
            }
            for (Path directory : found) {
                Path relative = base.relativize(directory);
                if (ignored.stream().noneMatch(one -> one.matches(relative))) {
                    open.add(directory);
                }
            }
        }
    }

    private static Optional<String> glob(Node item) {
        return Optional.ofNullable(YamlText.scalar(item))
                .map(text -> text.replaceFirst("^\\./", "").replaceFirst("/$", ""));
    }

    private @Nullable Path named(Path base, String path) {
        try {
            Path directory = base.resolve(path).normalize();
            return isPackage(directory) ? directory : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    // Searched from the folder the glob names in full, and no deeper than it reaches.
    private List<Path> matching(Path base, String glob) throws IOException {
        PathMatcher wanted = matcher(glob).orElse(null);
        if (wanted == null) {
            return List.of();
        }
        String[] parts = glob.split("/");
        int plain = 0;
        while (plain < parts.length && !WILDCARD.matcher(parts[plain]).find()) {
            plain++;
        }
        Path from = base.resolve(String.join("/", List.of(parts).subList(0, plain))).normalize();
        if (!from.startsWith(root) || !Files.isDirectory(from, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        // A group may hold a separator, so only a glob without one says how deep it reaches.
        boolean bounded = !glob.contains("**") && !glob.contains("{");
        int depth = bounded ? parts.length - plain : Integer.MAX_VALUE - 1;
        return search(from, depth, Set.of()).stream()
                .filter(directory -> !directory.equals(base))
                .filter(directory -> wanted.matches(base.relativize(directory)))
                .toList();
    }

    private static Optional<PathMatcher> matcher(String glob) {
        try {
            return Optional.of(FileSystems.getDefault().getPathMatcher("glob:" + glob));
        } catch (PatternSyntaxException | InvalidPathException e) {
            // No glob: it names no package, for pub either.
            return Optional.empty();
        }
    }

    private @Nullable Member add(Path directory) {
        Path pubspec = directory.resolve(PUBSPEC);
        Node content = yaml(pubspec, unread);
        if (content == null) {
            return null;
        }
        Path overrides = directory.resolve(OVERRIDES);
        Node overridden = Files.isRegularFile(overrides) ? yaml(overrides, missed) : null;
        Member member = new Member(directory, pubspec, content, overridden);
        members.put(directory, member);
        return member;
    }

    private static @Nullable Node yaml(Path file, List<Unread> failed) {
        String text = BoundedFile.text(file, BoundedFile.BY_HAND).orElse(null);
        if (text == null) {
            failed.add(new Unread(file, 1, "too large or not readable"));
            return null;
        }
        try {
            Node root = YamlText.parse(text).root();
            if (root == null) {
                failed.add(new Unread(file, 1, "empty"));
            }
            return root;
        } catch (IOException e) {
            failed.add(new Unread(file, 1, String.valueOf(e.getMessage())));
            return null;
        }
    }

    // Whether a package of the checkout's own lies there, not one a link leads out to.
    private boolean isPackage(Path directory) {
        Path pubspec = directory.resolve(PUBSPEC);
        try {
            return Files.isRegularFile(pubspec) && pubspec.toRealPath().startsWith(root);
        } catch (IOException e) {
            return false;
        }
    }

    private List<Path> search(Path from, int depth, Set<String> notEntered) throws IOException {
        List<Path> found = new ArrayList<>();
        Files.walkFileTree(
                from,
                Set.of(),
                // A folder at the last level is not entered, so its pubspec needs one more.
                depth + 1,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(
                            Path directory, BasicFileAttributes attributes) {
                        String name = String.valueOf(directory.getFileName());
                        if (!directory.equals(from)
                                && (name.startsWith(".") || notEntered.contains(name))) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        if (++directories > MOST_DIRECTORIES) {
                            return FileVisitResult.TERMINATE;
                        }
                        if (isPackage(directory)) {
                            found.add(directory);
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException e) {
                        String name = String.valueOf(file.getFileName());
                        if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)
                                && !name.startsWith(".")
                                && !notEntered.contains(name)) {
                            missed.add(new Unread(file, 0, "the folder cannot be entered"));
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
        return found;
    }
}
