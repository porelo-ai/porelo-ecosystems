package org.fuin.porelo.ecosystem.flutter;

import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.YamlText;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.nodes.Node;

/**
 * Whether the package sqlite3 downloads its library while the app is built, which no file says:
 * since version 3 its build hook does, unless the pubspec takes the library from elsewhere.
 */
final class SqliteDownload {
    static final String PACKAGE = "sqlite3";

    /** The first version of each package known that brings a sqlite3 with that hook. */
    static final Map<String, SdkVersion> FIRST =
            Map.of(
                    PACKAGE,
                    new SdkVersion(3, 0, 0),
                    "sqflite_common_ffi",
                    new SdkVersion(2, 4, 0),
                    "sqflite_common_ffi_web",
                    new SdkVersion(1, 1, 0),
                    "drift",
                    new SdkVersion(2, 32, 0),
                    "drift_dev",
                    new SdkVersion(2, 32, 0),
                    "drift_flutter",
                    new SdkVersion(0, 3, 0),
                    "sqlite_async",
                    new SdkVersion(0, 14, 0),
                    "powersync",
                    new SdkVersion(2, 0, 0));

    private static final int FIRST_WITH_A_HOOK = 3;
    private static final Pattern MAJOR = Pattern.compile("(\\d{1,6})\\..*");
    private static final Set<String> NO_DOWNLOAD =
            Set.of("system", "process", "executable", "source");

    private SqliteDownload() {}

    /** Whether a locked version has the hook. */
    static boolean hasHook(@Nullable String version) {
        Matcher major = MAJOR.matcher(version == null ? "" : version);
        return major.matches() && Integer.parseInt(major.group(1)) >= FIRST_WITH_A_HOOK;
    }

    /** Whether the hook downloads the library in a build for Linux, by the pubspec's settings. */
    static boolean happens(Node pubspec) {
        Node source = setting(pubspec, "source");
        // Written alone or for each system.
        if (YamlText.scalar(source) == null) {
            Node linux = YamlText.get(source, "linux");
            source = linux == null ? YamlText.get(source, "default") : linux;
        }
        String taken = YamlText.scalar(source);
        return taken == null || !NO_DOWNLOAD.contains(taken);
    }

    /** The address it downloads from instead of its releases, if the pubspec names one. */
    static @Nullable Node server(Node pubspec) {
        return setting(pubspec, "url_pattern");
    }

    private static @Nullable Node setting(Node pubspec, String name) {
        return YamlText.get(pubspec, "hooks", "user_defines", PACKAGE, name);
    }
}
