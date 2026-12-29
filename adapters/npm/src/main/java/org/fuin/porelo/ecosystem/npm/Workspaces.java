package org.fuin.porelo.ecosystem.npm;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.PatternSyntaxException;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.YamlText;

/** The packages of a checkout: the root, and those it names as its workspaces. */
final class Workspaces {
    private static final int MOST_FOLDERS = 20_000;
    private static final int MOST_PACKAGES = 2000;

    /** A package's folder and its {@code package.json}. */
    record Package(Path folder, JsonNode manifest) {}

    private final Path root;
    private final List<PathMatcher> named = new ArrayList<>();
    private final List<PathMatcher> leftOut = new ArrayList<>();
    private final List<Path> folders = new ArrayList<>();
    private int seen;

    private Workspaces(Path root) {
        this.root = root;
    }

    /** The root first, then the packages named, by their path. */
    static List<Package> of(Checkout checkout) {
        Workspaces workspaces = new Workspaces(checkout.root());
        workspaces.patterns(checkout).forEach(workspaces::take);
        List<Package> all = new ArrayList<>();
        all.add(new Package(checkout.root(), checkout.manifest()));
        if (!workspaces.named.isEmpty()) {
            workspaces.walk();
        }
        workspaces.folders.stream()
                .sorted(Comparator.naturalOrder())
                .flatMap(folder -> read(folder).stream())
                .forEach(all::add);
        return all;
    }

    private List<String> patterns(Checkout checkout) {
        List<String> all = new ArrayList<>();
        JsonNode manifest = checkout.manifest();
        Optional<JsonNode> own = manifest.at("workspaces");
        own.filter(JsonNode::isArray).or(() -> manifest.at("workspaces", "packages")).stream()
                .flatMap(list -> list.items().stream())
                .flatMap(item -> item.text().stream())
                .forEach(all::add);
        BoundedFile.text(checkout.file("pnpm-workspace.yaml"), BoundedFile.BY_HAND)
                .map(Workspaces::pnpm)
                .ifPresent(all::addAll);
        return all;
    }

    private static List<String> pnpm(String text) {
        try {
            return YamlText.items(YamlText.get(YamlText.parse(text).root(), "packages")).stream()
                    .map(YamlText::scalar)
                    .filter(Objects::nonNull)
                    .toList();
        } catch (IOException e) {
            // A broken file names no package, for pnpm either.
            return List.of();
        }
    }

    private void take(String pattern) {
        boolean without = pattern.startsWith("!");
        String glob =
                (without ? pattern.substring(1) : pattern)
                        .replaceFirst("^\\.?/", "")
                        .replaceFirst("/+$", "");
        List<PathMatcher> into = without ? leftOut : named;
        try {
            into.add(FileSystems.getDefault().getPathMatcher("glob:" + glob));
            // Java's ** needs the slash behind it, a package manager's takes no folder too.
            if (glob.contains("**/")) {
                into.add(
                        FileSystems.getDefault().getPathMatcher("glob:" + glob.replace("**/", "")));
            }
        } catch (PatternSyntaxException | InvalidPathException e) {
            // No glob, so it names no package.
        }
    }

    // No link is followed, so the walk stays inside the checkout.
    private void walk() {
        try {
            Files.walkFileTree(
                    root,
                    new SimpleFileVisitor<>() {
                        @Override
                        public FileVisitResult preVisitDirectory(
                                Path folder, BasicFileAttributes attributes) {
                            return visit(folder);
                        }

                        @Override
                        public FileVisitResult visitFileFailed(Path file, IOException e) {
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult postVisitDirectory(Path folder, IOException e) {
                            return FileVisitResult.CONTINUE;
                        }
                    });
        } catch (IOException e) {
            folders.clear();
        }
    }

    private FileVisitResult visit(Path folder) {
        if (folder.equals(root)) {
            return FileVisitResult.CONTINUE;
        }
        String name = folder.getFileName().toString();
        if (name.startsWith(".") || name.equals("node_modules")) {
            return FileVisitResult.SKIP_SUBTREE;
        }
        Path relative = root.relativize(folder);
        if (named.stream().anyMatch(one -> one.matches(relative))
                && leftOut.stream().noneMatch(one -> one.matches(relative))
                && Files.isRegularFile(folder.resolve(Checkout.MANIFEST))) {
            folders.add(folder);
        }
        if (++seen > MOST_FOLDERS || folders.size() > MOST_PACKAGES) {
            // Which ones were met first is chance, so none counts.
            folders.clear();
            return FileVisitResult.TERMINATE;
        }
        return FileVisitResult.CONTINUE;
    }

    private static Optional<Package> read(Path folder) {
        return BoundedFile.text(folder.resolve(Checkout.MANIFEST), BoundedFile.BY_HAND)
                .flatMap(
                        text -> {
                            try {
                                return Optional.of(new Package(folder, JsonNode.parse(text)));
                            } catch (IOException e) {
                                return Optional.empty();
                            }
                        });
    }
}
