package org.fuin.porelo.ecosystem.pip;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.pip.ProjectFile.Written;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.BoundedFile;
import org.fuin.porelo.ecosystem.shared.JsonNode;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;

/** The hosts an installation downloads from. A login in an address goes nowhere. */
final class IndexHosts {
    /** The repository that stands for the person's {@code index-url}. */
    static final String INDEX = "index";

    /** What the name of a repository for an {@code extra-index-url} begins with. */
    static final String EXTRA = "extra-";

    /** What the name of a repository ends with whose index is its folder {@code simple}. */
    static final String BELOW = "-simple";

    private static final String SIMPLE = "simple";
    private static final String PYPI = "pypi.org";

    // The locks written line by line; uv, Poetry, PDM and pip each keep an address under these.
    private static final List<String> LOCKS =
            List.of("uv.lock", "poetry.lock", "pdm.lock", "pylock.toml");
    private static final Pattern LOCKED =
            Pattern.compile("\\b(?:registry|url|git|index)\\s*=\\s*\"");

    private static final Set<String> INDEX_KEYS = Set.of("index-url", "extra-index-url");
    private static final Set<String> SOURCE_TABLES = Set.of("index", "source");
    private static final Set<String> DOWNLOAD_KEYS = Set.of("url", "git", "find-links");
    // What uv reads from a uv.toml alone where there is one.
    private static final Set<String> UV_ADDRESSES =
            Set.of("index", "index-url", "extra-index-url", "find-links");
    // A name, its extras, and the address it is taken from, with or without blanks between.
    private static final Pattern DIRECT =
            Pattern.compile(
                    "^\\s*[A-Za-z0-9][A-Za-z0-9._-]*\\s*(?:\\[[^\\]]*\\]\\s*)?@"
                            + "\\s*(?:[a-z]+\\+)?(?:(?:https?|ssh|git)://|[\\w.-]+@)");

    // A line of set_env in a tox.ini, behind a condition such as "py312:" or without one.
    private static final Pattern TOX_VARIABLE =
            Pattern.compile(
                    "(?:[^=]*:)?\\s*(PIP_INDEX_URL|PIP_EXTRA_INDEX_URL|PIP_FIND_LINKS)"
                            + "\\s*=(.*)");

    // Taken from another section or the environment; {toxinidir} and the like begin a folder.
    private static final Pattern TOX_SUBSTITUTE = Pattern.compile("\\{(?:\\[|env:).*");

    // pip asks such a file at the index itself, past the broker that adds the login.
    private static final String FILES_BY_FULL_ADDRESS =
            "; an install may fail if the index names its files by its full address";

    private static final String BY_PIP = "pip takes this address before its own settings";
    private static final String BY_PROJECT = "its tool takes this address from the checkout alone";

    private final Reading reading;
    private final ProjectFile project;
    private final ProjectFile uvToml;
    private final IniFile setup;
    private final Set<String> named = new HashSet<>();
    private boolean pypi;

    IndexHosts(Reading reading, ProjectFile project, ProjectFile uvToml, IniFile setup) {
        this.reading = reading;
        this.project = project;
        this.uvToml = uvToml;
        this.setup = setup;
    }

    /**
     * Adds the hosts the checkout names, then those of pip's own settings.
     *
     * @param settings pip's own settings
     * @param uv whether uv runs the project
     */
    void collect(PipSettings settings, boolean uv) {
        for (RequirementsFiles.Named one : RequirementsFiles.addresses(reading)) {
            host(one.address(), one.file(), one.line(), one.index() ? BY_PIP : "");
        }
        projectFile();
        uvToml.texts().stream()
                .filter(one -> UV_ADDRESSES.contains(one.path().getFirst()))
                .forEach(one -> ofTool(uvToml, one));
        setupFile();
        toxFile();
        LOCKS.forEach(this::lock);
        pipenvsLock();
        boolean replaced = settings(settings, uv);
        if (!replaced || uv || pypi || named.contains(PYPI) || installedByOthers()) {
            Place machine = new Place("", 0, Origin.MACHINE);
            add(PYPI, machine, "the index pip and uv ask by default");
            add("files.pythonhosted.org", machine, "where pypi.org keeps its files");
        }
    }

    // Poetry and PDM ask pypi.org whatever a pip.conf says.
    private boolean installedByOthers() {
        return project.holds("tool", "poetry")
                || project.holds("tool", "pdm")
                || Stream.of("poetry.lock", "pdm.lock")
                        .anyMatch(name -> Files.isRegularFile(reading.checkout().resolve(name)));
    }

    private void setupFile() {
        Path file = reading.checkout().resolve("setup.cfg");
        Stream.concat(
                        setup.value("options", "install_requires").stream(),
                        setup.values("options.extras_require").stream())
                .forEach(one -> hosts(one.text(), file, one.number(), ""));
    }

    private void toxFile() {
        Path file = reading.checkout().resolve("tox.ini");
        IniFile tox = IniFile.parse(reading.text(file, BoundedFile.BY_HAND).orElse(""));
        for (String section : tox.sections()) {
            if (!section.equals("testenv") && !section.startsWith("testenv:")) {
                continue;
            }
            // The second is its older name.
            for (String name : List.of("set_env", "setenv")) {
                for (IniFile.Line line : tox.value(section, name)) {
                    Matcher variable = TOX_VARIABLE.matcher(line.text());
                    if (variable.matches()) {
                        String index = variable.group(1).endsWith("INDEX_URL") ? BY_PIP : "";
                        String value = variable.group(2).strip();
                        if (TOX_SUBSTITUTE.matcher(value).matches()
                                && WebAddress.in(value).isEmpty()) {
                            reading.hidden(file, line.number(), RequirementsFiles.IN_A_VARIABLE);
                        }
                        hosts(value, file, line.number(), index);
                    }
                }
            }
        }
    }

    private void projectFile() {
        for (List<String> path :
                List.of(
                        List.of("build-system", "requires"),
                        List.of("project", "dependencies"),
                        List.of("project", "optional-dependencies"),
                        List.of("dependency-groups"))) {
            project.texts(path.toArray(String[]::new))
                    .forEach(one -> hosts(one.text(), project.file(), one.line(), ""));
        }
        for (String tool : List.of("uv", "poetry", "pdm")) {
            boolean elsewhere = tool.equals("uv") && Files.isRegularFile(uvToml.file());
            project.texts("tool", tool).stream()
                    .filter(
                            one ->
                                    !elsewhere
                                            || !UV_ADDRESSES.contains(
                                                    one.path().size() > 2 ? one.path().get(2) : ""))
                    .forEach(one -> ofTool(project, one));
        }
    }

    // [tool.poetry.urls] and the like name addresses nothing downloads from.
    private void ofTool(ProjectFile from, Written one) {
        List<String> path = one.path();
        String table = path.size() < 2 ? "" : path.get(path.size() - 2);
        if (INDEX_KEYS.contains(one.key())
                || one.key().equals("url") && SOURCE_TABLES.contains(table)) {
            hosts(one.text(), from.file(), one.line(), BY_PROJECT);
        } else if (DOWNLOAD_KEYS.contains(one.key()) && !table.equals("urls")
                || DIRECT.matcher(one.text()).find()) {
            hosts(one.text(), from.file(), one.line(), "");
        }
    }

    private void lock(String name) {
        Path file = reading.checkout().resolve(name);
        int[] line = {0};
        reading.text(file, BoundedFile.LOCK)
                .ifPresent(
                        text ->
                                text.lines()
                                        .forEach(
                                                one -> {
                                                    line[0]++;
                                                    if (LOCKED.matcher(one).find()) {
                                                        hosts(one, file, line[0], "");
                                                    }
                                                }));
    }

    private void pipenvsLock() {
        Path file = reading.checkout().resolve("Pipfile.lock");
        String text = reading.text(file, BoundedFile.LOCK).orElse("");
        if (text.isEmpty()) {
            return;
        }
        try {
            JsonNode.parse(text).at("_meta", "sources").stream()
                    .flatMap(sources -> sources.items().stream())
                    .flatMap(source -> source.at("url").stream())
                    .forEach(url -> hosts(url.text().orElse(""), file, url.line(), BY_PROJECT));
        } catch (IOException e) {
            reading.hidden(file, 0, "is no JSON that can be read, so its sources are not known");
        }
    }

    /** Whether the settings name an index in the place of pypi.org. */
    private boolean settings(PipSettings settings, boolean uv) {
        for (PipSettings.Setting links : settings.value("find-links")) {
            hosts(links.line().text(), links.file(), links.line().number(), "");
        }
        List<PipSettings.Setting> index = settings.value("index-url");
        for (PipSettings.Setting one : index) {
            repository(INDEX, one.line().text(), one, uv);
        }
        int extras = 0;
        for (PipSettings.Setting one : settings.value("extra-index-url")) {
            for (String address : one.line().text().split("\\s+")) {
                repository(EXTRA + ++extras, address, one, uv);
            }
        }
        return !index.isEmpty();
    }

    private void repository(String name, String address, PipSettings.Setting at, boolean uv) {
        Path file = at.file();
        int line = at.line().number();
        for (WebAddress one : WebAddress.in(address)) {
            // It keeps its files on another host, whoever named it.
            pypi |= one.host().filter(PYPI::equals).isPresent();
            if (one.url().isEmpty()) {
                reading.hidden(
                        file,
                        line,
                        "names an index Porelo cannot declare, as it takes only an https address"
                                + " of a host with a plain path");
                continue;
            }
            String index = one.url().get().replaceFirst("/+$", "");
            // Many managers keep the files beside the index, where the broker must reach them too.
            boolean below = index.endsWith("/" + SIMPLE);
            String url =
                    below ? index.substring(0, index.length() - SIMPLE.length()) : one.url().get();
            reading.add(
                    Answers.rule(
                            "repository." + name + (below ? BELOW : ""),
                            url,
                            reading.place(file, line),
                            "an index pip's settings name"
                                    + (one.login()
                                            ? "; its login is not read: with one recorded for"
                                                    + " packages@"
                                                    + url
                                                    + " by 'porelo credentials declare', the task's"
                                                    + " broker adds it"
                                                    + FILES_BY_FULL_ADDRESS
                                            : "")));
            if (uv) {
                reading.leftOut(
                        file,
                        line,
                        "names an index for pip alone: uv reads no pip.conf, so the project's own"
                                + " installation does not ask it");
            }
        }
    }

    private void hosts(String text, Path file, int line, String index) {
        WebAddress.in(text).forEach(one -> host(one, file, line, index));
    }

    /**
     * Adds the host of an address the checkout names.
     *
     * @param index why a login cannot be added to it, when it is an index; else empty
     */
    private void host(WebAddress address, Path file, int line, String index) {
        if (address.host().isEmpty()) {
            // A lock repeats one address for every package.
            if (named.add(file + " " + address.web() + " " + address.at())) {
                unknown(address, file, line);
            }
            return;
        }
        String host = address.host().get();
        if (address.login() && named.add(file + " " + host)) {
            reading.leftOut(
                    file,
                    line,
                    "holds a login for "
                            + host
                            + ", which is not read, and a task cannot send one there yet"
                            + (index.isEmpty() ? "" : ": " + index));
        }
        add(
                host,
                reading.place(file, line),
                index.isEmpty() || host.equals(PYPI)
                        ? "an address the installation reads"
                        : "an index the installation asks; if it wants a login, a task cannot send"
                                + " one yet: "
                                + index);
    }

    private void unknown(WebAddress address, Path file, int line) {
        if (address.web()) {
            reading.hidden(file, line, "names an address whose host is not known from here");
        } else {
            reading.leftOut(
                    file,
                    line,
                    "names an address by ssh or git://, which cannot be opened by the rules"
                            + " here: they open hosts for http and https alone");
        }
    }

    private void add(String host, Place place, String note) {
        if (named.add(host)) {
            reading.add(Answers.rule("host." + host, host, place, note));
        }
    }
}
