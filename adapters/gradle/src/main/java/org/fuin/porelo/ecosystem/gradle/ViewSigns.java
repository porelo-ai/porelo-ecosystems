package org.fuin.porelo.ecosystem.gradle;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.JavaViews;
import org.fuin.porelo.ecosystem.shared.NotTheProgram;
import org.fuin.porelo.ecosystem.shared.SourceSearch;

/** Whether a build makes a program with a window or pages, by its scripts and its sources. */
final class ViewSigns {
    private static final Pattern IDE =
            Pattern.compile("org\\.jetbrains\\.intellij(?:\\.platform(?:\\.module)?)?");
    private static final String JAVAFX_PLUGIN = "org.openjfx.javafxplugin";
    // Not where a block comment ends further on that began before it.
    private static final Pattern REQUIRES_JAVAFX =
            Pattern.compile(
                    "^(?:[^/*\\n]*[{;])?[ \\t]*requires\\s+(?:(?:transitive|static)\\s+)*"
                            + "javafx\\.(?:controls|fxml)\\s*;"
                            + "(?![^*/]*+(?:(?:\\*++(?!/)|/(?!\\*))[^*/]*+)*+\\*++/)",
                    Pattern.MULTILINE);
    private static final Pattern COMPOSE =
            Pattern.compile("\\bcompose\\s*\\.\\s*desktop\\s*(?:\\.\\s*application\\s*)?\\{");
    private static final Pattern DESKTOP = Pattern.compile("\\bdesktop\\s*\\{");
    private static final Pattern APPLICATION = Pattern.compile("\\bapplication\\b");
    private static final Pattern MAIN_CLASS =
            Pattern.compile(
                    "\\bmainClass(?:Name)?\\s*(?:=|\\.\\s*set\\s*\\()|[\"']Main-Class[\"']");
    private static final Pattern LIBRARY =
            Pattern.compile(
                    "[\"']([\\w.-]+:[\\w.-]+)(?::[^\"'\\n]*)?[\"']"
                            + "|\\bgroup\\s*[:=]\\s*[\"']([\\w.-]+)[\"']\\s*,"
                            + "\\s*name\\s*[:=]\\s*[\"']([\\w.-]+)[\"']"
                            + "|\\blibs\\.([\\w.]+)");
    private static final Pattern FOR_TESTS = Pattern.compile("^\\s*(?:test|\\w+Test)\\w*");

    private final BuildFiles files;
    private final FilePlaces places;
    private final List<Script> scripts;

    private ViewSigns(BuildFiles files, Path root, FilePlaces places) {
        this.files = files;
        this.places = places;
        this.scripts =
                files.scripts().stream()
                        .filter(one -> !NotTheProgram.holds(root, folder(one)))
                        .toList();
    }

    /** The one proposal for the build, if it gives a sign. */
    static Optional<Finding> of(BuildFiles files, Path root, FilePlaces places) {
        ViewSigns signs = new ViewSigns(files, root, places);
        // The sources are searched only when nothing cheaper has answered.
        return signs.pages().or(signs::platform).or(signs::window);
    }

    private Optional<Finding> pages() {
        return plugin("com.vaadin"::equals, true, "pages made with Vaadin")
                .or(
                        () ->
                                plugin("org.springframework.boot"::equals, true, "")
                                        .flatMap(boot -> springPages()));
    }

    private Optional<Finding> springPages() {
        return library(JavaViews::isSpringTemplate, true, "pages a Spring Boot program serves")
                .or(
                        () ->
                                JavaViews.springPage(modules())
                                        .map(
                                                page ->
                                                        Answers.view(
                                                                true,
                                                                places.of(page, 0),
                                                                "a page a Spring Boot program"
                                                                        + " serves")));
    }

    private Optional<Finding> platform() {
        return plugin(id -> IDE.matcher(id).matches(), false, "a plugin for a JetBrains IDE")
                .or(this::compose);
    }

    private Optional<Finding> compose() {
        if (plugin("org.jetbrains.compose"::equals, false, "").isEmpty()) {
            return Optional.empty();
        }
        return first(
                script ->
                        Stream.concat(
                                        script.find(COMPOSE).stream(),
                                        script.find(DESKTOP).stream()
                                                .filter(
                                                        one ->
                                                                script.blocksAt(one.start())
                                                                        .contains("compose")))
                                .map(Matcher::start)
                                .toList(),
                false,
                "a desktop program made with Compose");
    }

    private Optional<Finding> window() {
        if (!makesAProgram()) {
            return Optional.empty();
        }
        String javafx = "a program made with JavaFX";
        return plugin(JAVAFX_PLUGIN::equals, false, javafx)
                .or(() -> library(name -> name.startsWith("org.openjfx:"), false, javafx))
                .or(() -> moduleFile(javafx))
                .or(
                        () ->
                                JavaViews.swing(modules().stream().map(ViewSigns::sources).toList())
                                        .map(this::swing));
    }

    private Finding swing(SourceSearch.Found found) {
        return Answers.view(false, places.of(found.file(), found.line()), JavaViews.SWING);
    }

    private boolean makesAProgram() {
        return scripts.stream().anyMatch(this::makesAProgram);
    }

    private boolean makesAProgram(Script script) {
        return files.plugins(script).stream().anyMatch(one -> one.id().equals("application"))
                || script.find(APPLICATION).stream()
                        .anyMatch(one -> script.blocksAt(one.start()).contains("plugins"))
                || script.find(MAIN_CLASS).stream().anyMatch(one -> !runsAnything(script, one));
    }

    // By its own script, or by a convention plugin of the build's own, whose script has its name.
    private boolean isAProgram(Script script) {
        return isAProgram(script, new HashSet<>());
    }

    private boolean isAProgram(Script script, Set<Path> seen) {
        if (!seen.add(script.file())) {
            return false;
        }
        return makesAProgram(script)
                || files.plugins(script).stream()
                        .filter(BuildFiles.Plugin::applied)
                        .anyMatch(
                                plugin ->
                                        scripts.stream()
                                                .filter(one -> isOf(plugin.id(), one))
                                                .anyMatch(one -> isAProgram(one, seen)));
    }

    private static boolean isOf(String plugin, Script script) {
        String name = script.file().getFileName().toString();
        return name.equals(plugin + ".gradle") || name.equals(plugin + ".gradle.kts");
    }

    // A library requires JavaFX in the same way, so the module itself must make the program.
    private Optional<Finding> moduleFile(String note) {
        SourceSearch required = new SourceSearch(file -> true, folder -> false, REQUIRES_JAVAFX);
        return scripts.stream()
                .filter(this::isAProgram)
                .map(script -> folder(script).resolve("src/main/java/module-info.java"))
                .flatMap(file -> required.in(file).stream())
                .findFirst()
                .map(one -> Answers.view(false, places.of(one.file(), one.line()), note));
    }

    // A task that runs a class is mostly a generator of the build's own.
    private static boolean runsAnything(Script script, Matcher mainClass) {
        return script.blocksAt(mainClass.start()).stream().anyMatch(b -> b.contains("JavaExec"));
    }

    private Optional<Finding> plugin(Predicate<String> wanted, boolean browser, String note) {
        return first(
                script ->
                        files.plugins(script).stream()
                                .filter(one -> one.applied() && wanted.test(one.id()))
                                .map(BuildFiles.Plugin::offset)
                                .toList(),
                browser,
                note);
    }

    private Optional<Finding> library(Predicate<String> wanted, boolean browser, String note) {
        return first(
                script ->
                        script.find(LIBRARY).stream()
                                .filter(one -> wanted.test(library(script, one)))
                                .filter(
                                        one ->
                                                script.blocksAt(one.start())
                                                        .contains("dependencies"))
                                .filter(
                                        one ->
                                                !FOR_TESTS
                                                        .matcher(script.before(one.start()))
                                                        .find())
                                .map(Matcher::start)
                                .toList(),
                browser,
                note);
    }

    private String library(Script script, Matcher one) {
        if (one.group(1) != null) {
            return one.group(1);
        }
        return one.group(2) != null
                ? one.group(2) + ":" + one.group(3)
                : files.catalog(script).library(one.group(4)).orElse("");
    }

    private interface Signs {
        List<Integer> in(Script script);
    }

    private Optional<Finding> first(Signs signs, boolean browser, String note) {
        for (Script script : scripts) {
            List<Integer> found = signs.in(script);
            if (!found.isEmpty()) {
                return Optional.of(
                        Answers.view(
                                browser,
                                places.of(script.file(), script.line(found.getFirst())),
                                note));
            }
        }
        return Optional.empty();
    }

    private static Path folder(Script script) {
        return script.file().resolveSibling("");
    }

    private List<Path> modules() {
        List<Path> folders = new ArrayList<>();
        scripts.stream().map(ViewSigns::folder).distinct().forEach(folders::add);
        return folders;
    }

    // An older build keeps its main sources in src itself, with the tests elsewhere.
    private static Path sources(Path module) {
        Path main = module.resolve("src/main");
        return Files.isDirectory(main) ? main.resolve("java") : module.resolve("src");
    }
}
