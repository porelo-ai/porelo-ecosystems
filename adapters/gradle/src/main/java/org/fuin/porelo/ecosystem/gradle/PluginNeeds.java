package org.fuin.porelo.ecosystem.gradle;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.Place;

/** What plugins need beside a JDK and their repositories, said to the person. */
final class PluginNeeds {
    private static final Pattern SCAN =
            Pattern.compile("^com\\.gradle\\.(?:develocity|enterprise|build-scan)$");
    private static final Pattern INCLUDE = Pattern.compile("\\binclude\\b");
    private static final Pattern MODULE = Pattern.compile("[\"'](:?[\\w.:-]+)[\"']");
    private static final Pattern NATIVE =
            Pattern.compile("\\bnativeImageCapable\\s*(?:=|\\.set\\s*\\()\\s*true");
    private static final String NATIVE_PLUGIN = "org.graalvm.buildtools.native";

    private final BuildFiles files;
    private final FilePlaces places;
    private final List<Unplaced> all = new ArrayList<>();

    private PluginNeeds(BuildFiles files, FilePlaces places) {
        this.files = files;
        this.places = places;
    }

    /** The notes of a build. */
    static List<Unplaced> of(BuildFiles files, Path root, FilePlaces places) {
        PluginNeeds needs = new PluginNeeds(files, places);
        files.settings(root)
                .ifPresent(
                        settings -> {
                            needs.scan(settings);
                            needs.android(root, settings);
                        });
        files.scripts().forEach(needs::nativeImage);
        return List.copyOf(needs.all);
    }

    private void scan(Script settings) {
        for (BuildFiles.Plugin plugin : files.plugins(settings)) {
            if (SCAN.matcher(plugin.id()).find()) {
                note(
                        false,
                        settings,
                        plugin.offset(),
                        "may publish a build scan of every build to gradle.com; its host"
                                + " scans-in.gradle.com stays closed, as a scan carries what the"
                                + " build does out of the task and no build needs it");
            }
        }
    }

    private void nativeImage(Script script) {
        Stream<Integer> asked =
                Stream.concat(
                        script.find(NATIVE).stream().map(Matcher::start),
                        files.plugins(script).stream()
                                .filter(plugin -> plugin.id().equals(NATIVE_PLUGIN))
                                .map(BuildFiles.Plugin::offset));
        for (int one : asked.toList()) {
            note(
                    true,
                    script,
                    one,
                    "asks for a JDK with native-image, which is not installed: a task that builds"
                            + " a native executable stops on it");
        }
    }

    // Only a module included whatever stands around: one behind an if waits for its SDK itself.
    private void android(Path root, Script settings) {
        int read = 0;
        for (Matcher include : settings.find(INCLUDE)) {
            if (include.start() < read) {
                continue;
            }
            read = settings.statementEnd(include.end());
            if (settings.blocksAt(include.start()).stream().anyMatch(b -> b.startsWith("if"))) {
                continue;
            }
            Matcher module = MODULE.matcher(settings.text().substring(include.end(), read));
            while (module.find()) {
                Path folder =
                        root.resolve(module.group(1).replaceFirst("^:", "").replace(':', '/'));
                files.script(folder, "build.gradle").ifPresent(this::androidPlugin);
            }
        }
    }

    private void androidPlugin(Script script) {
        files.plugins(script).stream()
                .filter(plugin -> plugin.id().startsWith("com.android."))
                .findFirst()
                .ifPresent(
                        plugin ->
                                note(
                                        true,
                                        script,
                                        plugin.offset(),
                                        "needs the Android SDK, which is not installed: its license"
                                                + " is yours to accept; the build stops until"
                                                + " ANDROID_HOME names one"));
    }

    private void note(boolean failure, Script script, int offset, String note) {
        Place at = places.of(script.file(), script.line(offset));
        all.add(new Unplaced(at.file(), at.line(), note, failure));
    }
}
