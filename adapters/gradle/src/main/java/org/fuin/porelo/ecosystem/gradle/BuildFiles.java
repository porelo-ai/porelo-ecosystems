package org.fuin.porelo.ecosystem.gradle;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.BoundedFile;

/**
 * The scripts one build reads: the checkout's own, {@code buildSrc}, the builds it includes by a
 * literal, and the convention plugins written as scripts. A folder with settings of its own that
 * nothing includes is another build and is left out.
 */
final class BuildFiles {
    private static final int MOST_SCRIPTS = 3000;
    private static final int DEEPEST = 32;
    private static final Set<String> NO_SOURCES = Set.of("build", "node_modules", "buildSrc");
    private static final Pattern INCLUDED_BUILD =
            Pattern.compile("\\bincludeBuild\\s*+\\(?+\\s*+[\"']([^\"'$\\n]+)[\"']");

    private static final Pattern PLUGIN =
            Pattern.compile(
                    "\\b(?:id|alias|apply)\\b[^\\n]{0,200}?(?:[\"']([\\w.-]+)[\"']|plugins\\.([\\w.]+))");

    private static final Pattern NOT_APPLIED = Pattern.compile("\\bapply\\b\\s*\\(?\\s*false\\b");

    /**
     * A plugin a script names.
     *
     * @param id its id, empty where the catalog holds none
     * @param offset where in the script
     * @param applied false where it is only named for the modules to apply
     */
    record Plugin(String id, int offset, boolean applied) {}

    /** Something of the build that is not read, and why. */
    record LeftOut(Path file, int line, String why) {}

    private final Path root;
    private final Map<Path, Script> scripts = new LinkedHashMap<>();
    private final Map<Path, Catalog> builds = new LinkedHashMap<>();
    private final List<Path> unread = new ArrayList<>();
    private final List<LeftOut> leftOut = new ArrayList<>();

    /**
     * Reads the scripts of a checkout.
     *
     * @param root the checkout's real path
     * @throws IOException when it cannot be listed
     */
    BuildFiles(Path root) throws IOException {
        this.root = root;
        readBuild(root, Catalog.of(root));
    }

    /** Whether a folder holds a build of Gradle's. */
    static boolean isBuild(Path folder) {
        return hasSettings(folder)
                || Files.isRegularFile(folder.resolve("build.gradle"))
                || Files.isRegularFile(folder.resolve("build.gradle.kts"));
    }

    /** Every script read, the settings of a build first. */
    List<Script> scripts() {
        return List.copyOf(scripts.values());
    }

    /** The folders of the builds read, the checkout first. */
    List<Path> builds() {
        return List.copyOf(builds.keySet());
    }

    /** The catalog a script's names mean: its own build's, else that of the build around it. */
    Catalog catalog(Script script) {
        return Objects.requireNonNull(builds.get(script.build()), "a script of a build read");
    }

    /** The plugins a script names by their id, by itself or through the catalog. */
    List<Plugin> plugins(Script script) {
        return script.find(PLUGIN).stream()
                .map(
                        one ->
                                new Plugin(
                                        one.group(1) != null
                                                ? one.group(1)
                                                : catalog(script).plugin(one.group(2)).orElse(""),
                                        one.start(),
                                        !NOT_APPLIED.matcher(script.statement(one.start())).find()))
                .toList();
    }

    /** The files that are there and could not be read. */
    List<Path> unread() {
        List<Path> all = new ArrayList<>(unread);
        builds.values().stream()
                .filter(Catalog::broken)
                .map(Catalog::file)
                .distinct()
                .forEach(all::add);
        return all;
    }

    /** What of the build lies beyond what is read. */
    List<LeftOut> leftOut() {
        return List.copyOf(leftOut);
    }

    /** The build's settings script. */
    Optional<Script> settings(Path build) {
        return script(build, "settings.gradle");
    }

    /** A script by its name, in Groovy or Kotlin. */
    Optional<Script> script(Path folder, String name) {
        return Optional.ofNullable(scripts.get(folder.resolve(name)))
                .or(() -> Optional.ofNullable(scripts.get(folder.resolve(name + ".kts"))));
    }

    private static boolean hasSettings(Path folder) {
        return Files.isRegularFile(folder.resolve("settings.gradle"))
                || Files.isRegularFile(folder.resolve("settings.gradle.kts"));
    }

    private void readBuild(Path build, Catalog outer) throws IOException {
        if (!build.startsWith(root) || !Files.isDirectory(build) || builds.containsKey(build)) {
            return;
        }
        Catalog catalog = Files.exists(build.resolve(Catalog.FILE)) ? Catalog.of(build) : outer;
        builds.put(build, catalog);
        read(build, build.resolve("settings.gradle"));
        read(build, build.resolve("settings.gradle.kts"));
        List<Path> included = new ArrayList<>();
        settings(build)
                .ifPresent(
                        settings -> {
                            for (Matcher one : settings.find(INCLUDED_BUILD)) {
                                Optional<Path> folder = folder(build, one.group(1));
                                folder.filter(f -> f.startsWith(root)).ifPresent(included::add);
                                if (folder.filter(f -> f.startsWith(root)).isEmpty()) {
                                    leftOut.add(
                                            new LeftOut(
                                                    settings.file(),
                                                    settings.line(one.start()),
                                                    "includes a build outside the checkout, which"
                                                            + " a task does not have and this"
                                                            + " answer does not read"));
                                }
                            }
                        });
        included.add(build.resolve("buildSrc"));
        walk(build);
        for (Path one : included) {
            readBuild(one, catalog);
        }
    }

    private static Optional<Path> folder(Path build, String written) {
        try {
            return Optional.of(build.resolve(written).normalize());
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    private void walk(Path build) throws IOException {
        Files.walkFileTree(
                build,
                Set.of(),
                DEEPEST,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes at) {
                        return dir.equals(build) || ofTheBuild(build, dir)
                                ? FileVisitResult.CONTINUE
                                : FileVisitResult.SKIP_SUBTREE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes at) {
                        if (at.isDirectory()) {
                            if (ofTheBuild(build, file)) {
                                leftOut.add(
                                        new LeftOut(
                                                file,
                                                0,
                                                "lies deeper than this answer reads, so a script in"
                                                        + " it is not in it"));
                            }
                            return FileVisitResult.CONTINUE;
                        }
                        String name = file.getFileName().toString();
                        if (name.endsWith(".gradle") || name.endsWith(".gradle.kts")) {
                            read(build, file);
                        }
                        if (scripts.size() < MOST_SCRIPTS) {
                            return FileVisitResult.CONTINUE;
                        }
                        leftOut.add(
                                new LeftOut(
                                        file,
                                        0,
                                        "is the last of "
                                                + MOST_SCRIPTS
                                                + " scripts read; those after it are not in this"
                                                + " answer"));
                        return FileVisitResult.TERMINATE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException e) {
                        return FileVisitResult.CONTINUE;
                    }
                });
    }

    private static boolean ofTheBuild(Path build, Path dir) {
        String name = dir.getFileName().toString();
        // Below src a folder is a package, whatever its name.
        boolean isPackage = build.relativize(dir).toString().contains("src/main/");
        if (name.startsWith(".") || !isPackage && NO_SOURCES.contains(name)) {
            return false;
        }
        // Under src only a convention plugin's script counts; a test's or a template's does not.
        Path parent = dir.getParent();
        if (parent != null && parent.endsWith("src")) {
            return name.equals("main");
        }
        if (parent != null && parent.endsWith("src/main")) {
            return name.equals("kotlin") || name.equals("groovy");
        }
        return !hasSettings(dir);
    }

    private void read(Path build, Path file) {
        if (scripts.containsKey(file) || unread.contains(file)) {
            return;
        }
        if (BoundedFile.unreadable(file, BoundedFile.BY_HAND)) {
            unread.add(file);
        }
        BoundedFile.text(file, BoundedFile.BY_HAND)
                .ifPresent(text -> scripts.put(file, new Script(build, file, text)));
    }
}
