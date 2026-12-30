package org.fuin.porelo.ecosystem.pip;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.NotTheProgram;
import org.fuin.porelo.ecosystem.shared.SourceSearch;
import org.fuin.porelo.ecosystem.shared.Workflows;

/** Whether a project is a program with a window or pages, by its files and its sources. */
final class ViewSigns {
    private static final Predicate<Path> PYTHON = SourceSearch.ending(".py");
    private static final Set<String> PAGES = Set.of("streamlit", "gradio", "dash", "nicegui");
    private static final Pattern WINDOWS =
            Pattern.compile("pyqt\\d?|pyside\\d?(?:-essentials)?|wxpython");
    private static final Pattern NOT_ITS_OWN =
            Pattern.compile("\\..*|node_modules|venv|env|site-packages|build|dist|__pycache__");
    private static final Pattern IMPORTS_TK =
            Pattern.compile("^[ \\t]*(?:import|from)\\s+tkinter\\b", Pattern.MULTILINE);
    private static final Pattern MAKES_TK =
            Pattern.compile(
                    "^(?![ \\t]*#).*(?:(?<!def )\\bTk\\(|\\bclass\\s+\\w+\\s*\\([^)\\n]*\\bTk\\b)",
                    Pattern.MULTILINE);
    private static final Pattern IMPORTS_GTK =
            Pattern.compile(
                    "^[ \\t]*from[ \\t]+gi\\.repository[ \\t]+import\\b"
                            + "(?:[ \\t]*\\([^)]*|[^(\\n]*)\\b(?:Gtk|Adw)\\b",
                    Pattern.MULTILINE);
    private static final Pattern MAKES_GTK =
            Pattern.compile(
                    "^(?![ \\t]*#).*(?:\\bclass\\s+\\w+\\s*\\([^)]*\\b(?:Gtk|Adw)\\.Application\\b"
                            + "|\\b(?:Gtk|Adw)\\.Application(?:\\.new)?\\(|\\bGtk\\.main\\()",
                    Pattern.MULTILINE);
    private static final Pattern IS_RUN =
            Pattern.compile("^if\\s+__name__\\s*==\\s*[\"']__main__[\"']", Pattern.MULTILINE);
    private static final Pattern MAKES_FLASK =
            Pattern.compile(
                    "^[ \\t]*(?:return\\b|[\\w.]+[ \\t]*(?::[^=\\n]+)?=)\\s*(?:flask\\.)?Flask\\(",
                    Pattern.MULTILINE);
    private static final Pattern IMPORTS_FLASK =
            Pattern.compile("^[ \\t]*(?:import|from)\\s+flask\\b", Pattern.MULTILINE);
    private static final Pattern TEMPLATE = Pattern.compile("(?:.*/)?templates/.*");
    private static final Pattern DJANGO = Pattern.compile("\\bdjango\\b");

    private final Reading reading;
    private final Path checkout;
    private final ProjectParts parts;

    ViewSigns(Reading reading, ProjectParts parts) {
        this.reading = reading;
        this.checkout = reading.checkout();
        this.parts = parts;
    }

    /** The one proposal, if the project gives a sign: one with a browser first. */
    Optional<Finding> proposal() {
        // The sources are searched only when nothing cheaper has answered.
        return library(PAGES::contains, true, "pages the program serves")
                .or(this::django)
                .or(this::flask)
                .or(this::declaredWindow)
                .or(
                        () ->
                                library(
                                        name -> WINDOWS.matcher(name).matches(),
                                        false,
                                        "a program with a window of its own"))
                .or(this::gtk)
                .or(this::tk);
    }

    private Optional<Finding> library(Predicate<String> wanted, boolean browser, String note) {
        if (parts.starts().isEmpty() && !parts.isLoose()) {
            return Optional.empty();
        }
        return parts.libraries().stream()
                .filter(one -> wanted.test(one.name()))
                .filter(one -> !parts.starts().isEmpty() || !parts.isOwn(one))
                .findFirst()
                .map(
                        one ->
                                Answers.view(
                                        browser,
                                        reading.place(one.file(), one.line()),
                                        note + ", made with " + one.name()));
    }

    private Optional<Finding> django() {
        return search(SourceSearch.ending("/manage.py"), DJANGO)
                .map(
                        found ->
                                Answers.view(
                                        true,
                                        reading.place(found.file(), 0),
                                        "pages a Django program serves"));
    }

    private Optional<Finding> flask() {
        return search(PYTHON, IMPORTS_FLASK, MAKES_FLASK)
                .filter(found -> hasTemplates())
                .map(found -> at(found, true, "pages a Flask program serves"));
    }

    private Optional<Finding> declaredWindow() {
        return parts.starts().stream()
                .filter(ProjectParts.Start::window)
                .findFirst()
                .map(
                        one ->
                                Answers.view(
                                        false,
                                        reading.place(one.file(), one.line()),
                                        "a start script declared to open a window"));
    }

    // A helper of a library opens such a window too, and PyGObject alone may serve for sound.
    private Optional<Finding> gtk() {
        if (parts.starts().isEmpty()
                || parts.libraries().stream().noneMatch(one -> one.name().equals("pygobject"))) {
            return Optional.empty();
        }
        return search(PYTHON, IMPORTS_GTK, MAKES_GTK)
                .map(found -> at(found, false, "a program that opens a GTK window"));
    }

    private Optional<Finding> tk() {
        SourceSearch started = new SourceSearch(PYTHON, this::isPassedBy, IMPORTS_TK, MAKES_TK);
        Optional<SourceSearch.Found> found =
                parts.starts().stream()
                        .flatMap(one -> files(one.module()))
                        .flatMap(file -> started.in(file).stream())
                        .findFirst();
        if (found.isEmpty() && parts.isLoose()) {
            found = search(PYTHON, IS_RUN, IMPORTS_TK, MAKES_TK);
        }
        return found.map(one -> at(one, false, "a program that opens a Tk window"));
    }

    private Stream<Path> files(String module) {
        String path = module.replace('.', '/');
        return Stream.of("", "src/")
                .flatMap(from -> Stream.of(from + path + ".py", from + path + "/__init__.py"))
                .map(checkout::resolve)
                .filter(file -> Workflows.inCheckout(checkout, file));
    }

    private Finding at(SourceSearch.Found found, boolean browser, String note) {
        return Answers.view(browser, reading.place(found.file(), found.line()), note);
    }

    private Optional<SourceSearch.Found> search(Predicate<Path> wanted, Pattern... patterns) {
        return new SourceSearch(wanted, this::isPassedBy, patterns).in(List.of(checkout));
    }

    private boolean hasTemplates() {
        return new SourceSearch(
                        file -> TEMPLATE.matcher(checkout.relativize(file).toString()).matches(),
                        this::isPassedBy)
                .in(List.of(checkout))
                .isPresent();
    }

    private boolean isPassedBy(Path folder) {
        return !folder.equals(checkout)
                && (NOT_ITS_OWN.matcher(folder.getFileName().toString()).matches()
                        || NotTheProgram.isName(folder.getFileName())
                        || !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS));
    }
}
