package org.fuin.porelo.ecosystem.flutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Lookup;
import org.fuin.porelo.ecosystem.shared.ToolArchives;
import org.fuin.porelo.ecosystem.shared.ToolLines;
import org.fuin.porelo.ecosystem.shared.ToolSource;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;

/** Adds to what was detected the image lines that install the one SDK the checkout needs. */
final class SdkResolver {
    private static final List<String> FLUTTER_PROGRAMS = List.of("bin/flutter", "bin/dart");
    private static final List<String> DART_PROGRAMS = List.of("bin/dart");

    private final SdkDownloads downloads;

    SdkResolver(VendorFetch fetch) {
        this.downloads = new SdkDownloads(fetch);
    }

    /** Answers what replaces {@code findings} and {@code tools}. */
    Resolution resolve(List<Finding> findings, List<Tool> tools) {
        Lookup lookup = new Lookup(tools);
        return lookup.answer(resolve(findings, lookup));
    }

    private List<Finding> resolve(List<Finding> findings, Lookup lookup) {
        Optional<Finding> flutter = find(findings, SdkNeeds.FLUTTER);
        Optional<Finding> dart = find(findings, SdkNeeds.DART);
        Optional<Finding> asked = flutter.or(() -> dart);
        if (asked.isEmpty() || isUnknown(flutter) || isUnknown(dart)) {
            return findings;
        }
        try {
            return flutter.isPresent()
                    ? withFlutter(findings, flutter.get(), dart, lookup)
                    : withDart(findings, asked.get(), lookup);
        } catch (ToolUnavailable e) {
            String why = Answers.missed(words(flutter, dart), e);
            lookup.settled(tool -> true, "", why, List.of());
            return replaced(
                    findings,
                    asked.get(),
                    Answers.notFound(asked.get(), words(flutter, dart), e, true));
        }
    }

    private List<Finding> withFlutter(
            List<Finding> findings, Finding flutter, Optional<Finding> dart, Lookup lookup) {
        SdkRange dartRange = dart.map(SdkResolver::range).orElse(SdkRange.ANY);
        SdkDownloads.WithDart found = downloads.flutter(range(flutter), dartRange);
        ToolArchives sdk = found.archives();
        String what = "Flutter " + sdk.version();
        List<Finding> all = chosen(findings, flutter, sdk, what);
        unpackedBy(sdk, flutter, what).ifPresent(all::add);
        all.add(aPackage(flutter, "unzip", "for what the Flutter tool downloads itself"));
        String line = ToolLines.install("flutter", sdk, FLUTTER_PROGRAMS);
        all.add(Answers.line(flutter, "run.2-flutter", line, sdk.said(what)));
        all.add(
                Answers.line(
                        flutter,
                        "run.3-flutter-folder",
                        FlutterFolder.LINE,
                        "the Flutter tool writes into its own folder"));
        List<Finding> added = all.subList(findings.size(), all.size());
        lookup.found("flutter", sdk, added);
        lookup.found(Lookup.is("dart"), sdk, found.dart(), added);
        return all;
    }

    private List<Finding> withDart(List<Finding> findings, Finding dart, Lookup lookup) {
        ToolArchives sdk = downloads.dart(range(dart));
        String what = "Dart " + sdk.version();
        List<Finding> all = chosen(findings, dart, sdk, what);
        unpackedBy(sdk, dart, what).ifPresent(all::add);
        String line = ToolLines.install("dart", sdk, DART_PROGRAMS);
        all.add(Answers.line(dart, "run.2-dart", line, sdk.said(what)));
        lookup.found("dart", sdk, all.subList(findings.size(), all.size()));
        return all;
    }

    // The prompt shows a tool's note but no image line's, so the choice is said at the tool.
    private static List<Finding> chosen(
            List<Finding> findings, Finding asked, ToolArchives sdk, String what) {
        String note =
                what
                        + " is installed"
                        + (range(asked).isExact() ? "" : ", the newest stable release that fits");
        return replaced(findings, asked, noted(asked, sdk.said(note)));
    }

    private static Optional<Finding> unpackedBy(ToolSource sdk, Finding at, String what) {
        return ToolLines.unpackedBy(sdk).map(name -> aPackage(at, name, "to unpack " + what));
    }

    private static Finding aPackage(Finding at, String name, String note) {
        return Answers.line(at, "package." + name, name, note);
    }

    private static Finding noted(Finding at, String more) {
        return Answers.line(at, at.key(), at.value(), at.note() + "; " + more);
    }

    private static List<Finding> replaced(List<Finding> findings, Finding old, Finding by) {
        List<Finding> all = new ArrayList<>(findings);
        all.replaceAll(one -> one.equals(old) ? by : one);
        return all;
    }

    private static String words(Optional<Finding> flutter, Optional<Finding> dart) {
        String ofDart = dart.map(one -> "Dart " + one.value()).orElse("");
        return flutter.map(
                        one ->
                                "Flutter "
                                        + one.value()
                                        + (ofDart.isEmpty() ? "" : " with " + ofDart))
                .orElse(ofDart);
    }

    // Detect wrote it, so it reads back.
    private static SdkRange range(Finding asked) {
        return SdkRange.parse(asked.value())
                .orElseThrow(() -> new ToolUnavailable("no version constraint"));
    }

    private static boolean isUnknown(Optional<Finding> finding) {
        return finding.filter(Finding::unknown).isPresent();
    }

    private static Optional<Finding> find(List<Finding> findings, String key) {
        return findings.stream().filter(one -> one.key().equals(key)).findFirst();
    }
}
