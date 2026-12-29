package org.fuin.porelo.ecosystem.flutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.NotTheProgram;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.fuin.porelo.ecosystem.shared.YamlText;

/** What the platform directories of Flutter packages ask for, each named once for all packages. */
final class Platforms {
    // The set Flutter's own documentation names for building a Linux desktop application.
    private static final List<String> LINUX_DESKTOP =
            List.of(
                    "clang",
                    "cmake",
                    "ninja-build",
                    "pkg-config",
                    "libgtk-3-dev",
                    "liblzma-dev",
                    "libstdc++-12-dev");

    private Platforms() {}

    static List<Finding> packages(List<Packages.Member> members, FilePlaces places) {
        return first(members, "linux/CMakeLists.txt").stream()
                .map(file -> places.of(file, 1))
                .flatMap(
                        at ->
                                LINUX_DESKTOP.stream()
                                        .map(
                                                name ->
                                                        Answers.imagePackage(
                                                                name,
                                                                at,
                                                                "for a Linux desktop application")))
                .toList();
    }

    /** The view of the first app with a page alone, else of the first with a window. */
    static Optional<Finding> view(List<Packages.Member> members, FilePlaces places) {
        List<Finding> views = new ArrayList<>();
        for (Packages.Member member : members) {
            if (!isApp(member, places)) {
                continue;
            }
            Path window = member.directory().resolve("linux/CMakeLists.txt");
            Path page = member.directory().resolve("web/index.html");
            if (Files.isRegularFile(window)) {
                views.add(Answers.view(false, places.of(window, 0), "a Linux desktop app"));
            } else if (Files.isRegularFile(page)) {
                views.add(Answers.view(true, places.of(page, 0), "a web app"));
            }
        }
        return Answers.oneView(views);
    }

    // A plugin has the folders of the platforms it serves, and a DevTools extension a page that
    // only DevTools shows.
    private static boolean isApp(Packages.Member member, FilePlaces places) {
        List<String> uses =
                member.dependencies().stream().map(one -> one.name().getValue()).toList();
        return uses.contains("flutter")
                && !uses.contains("devtools_extensions")
                && YamlText.get(member.content(), "flutter", "plugin") == null
                && !NotTheProgram.holds(places.checkout(), member.directory());
    }

    static List<Unplaced> notes(List<Packages.Member> members, FilePlaces places) {
        return first(members, "android/build.gradle", "android/build.gradle.kts").stream()
                .map(
                        file ->
                                Unplaced.failure(
                                        "an Android build needs the Android SDK, whose license"
                                                + " only a person can accept; it is not installed",
                                        places.of(file, 1)))
                .toList();
    }

    private static Optional<Path> first(List<Packages.Member> members, String... files) {
        return members.stream()
                .flatMap(member -> Stream.of(files).map(member.directory()::resolve))
                .filter(Files::isRegularFile)
                .findFirst();
    }
}
