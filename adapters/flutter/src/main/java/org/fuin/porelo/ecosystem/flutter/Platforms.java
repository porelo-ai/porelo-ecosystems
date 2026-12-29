package org.fuin.porelo.ecosystem.flutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.Unplaced;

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
