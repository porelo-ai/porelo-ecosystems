package org.fuin.porelo.ecosystem.flutter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.ProjectKind;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.FilePlaces;
import org.fuin.porelo.ecosystem.shared.Unplaced;

/**
 * What the packages of a checkout need.
 *
 * @param kind Flutter, or Dart alone
 * @param findings an SDK, system packages and hosts
 * @param tools the SDK, and the Dart inside Flutter's
 * @param unplaced what the answer cannot take into account
 */
record FlutterNeeds(
        ProjectKind kind, List<Finding> findings, List<Tool> tools, List<Unplaced> unplaced) {
    static FlutterNeeds of(Path checkout, Path home, Packages.Answer packages) {
        FilePlaces places = new FilePlaces(checkout, home, PubTokens.file(home));
        PubTokens tokens = PubTokens.read(home, places);
        SdkNeeds sdk = new SdkNeeds(places);
        PackageHosts hosts = new PackageHosts(places, tokens);
        for (Packages.Member member : packages.members()) {
            sdk.read(member);
        }
        hosts.read(packages.members());
        List<Finding> asked = sdk.findings();
        List<Finding> findings = new ArrayList<>(asked);
        List<Unplaced> unplaced = new ArrayList<>(notRead(packages, places));
        if (sdk.needsFlutter()) {
            findings.addAll(Platforms.packages(packages.members(), places));
            Platforms.view(packages.members(), places).ifPresent(findings::add);
            unplaced.addAll(Platforms.notes(packages.members(), places));
        }
        findings.addAll(hosts.findings());
        unplaced.addAll(sdk.leftOut());
        unplaced.addAll(hosts.unplaced());
        unplaced.addAll(tokens.unplaced());
        return new FlutterNeeds(
                sdk.needsFlutter()
                        ? new ProjectKind("flutter", "Flutter")
                        : new ProjectKind("dart", "Dart"),
                List.copyOf(findings),
                sdk.tools(asked),
                List.copyOf(unplaced));
    }

    private static List<Unplaced> notRead(Packages.Answer packages, FilePlaces places) {
        List<Unplaced> notes = new ArrayList<>();
        for (Packages.Unread one :
                Stream.concat(packages.unread().stream(), packages.missed().stream()).toList()) {
            notes.add(
                    Unplaced.failure(
                            "not read: " + one.why() + "; what it asks for is missing",
                            places.of(one.file(), one.line())));
        }
        if (packages.cut()) {
            notes.add(
                    Unplaced.failure(
                            "the checkout holds more directories than are looked through, so a"
                                    + " package may be missing",
                            places.of(packages.members().getFirst().pubspec(), 1)));
        }
        return notes;
    }
}
