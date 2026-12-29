package org.fuin.porelo.ecosystem.pip;

import java.util.ArrayList;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Lookup;
import org.fuin.porelo.ecosystem.shared.ToolArchives;
import org.fuin.porelo.ecosystem.shared.ToolLines;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;

/** Makes exact what detecting left to be fetched: a standalone Python and uv. */
final class ToolResolver {
    private final PythonDownloads pythons;
    private final UvDownloads uvs;

    ToolResolver(VendorFetch fetch) {
        this.pythons = new PythonDownloads(fetch);
        this.uvs = new UvDownloads(fetch);
    }

    /** Answers what replaces {@code findings} and {@code tools}. */
    Resolution resolve(List<Finding> findings, List<Tool> tools) {
        Lookup lookup = new Lookup(tools);
        List<Finding> all = new ArrayList<>();
        for (Finding finding : findings) {
            switch (finding.key()) {
                case PythonNeed.VERSION -> all.addAll(python(finding, tools, lookup));
                case ProjectTools.UV -> all.addAll(uv(finding, lookup));
                default -> all.add(finding);
            }
        }
        return lookup.answer(all);
    }

    private List<Finding> python(Finding asked, List<Tool> tools, Lookup lookup) {
        try {
            ToolArchives python = pythons.python(VersionRange.of(asked.value()));
            List<Finding> lines =
                    installed(
                            asked,
                            "Python",
                            python,
                            "run.1-python",
                            ToolLines.install("python", python));
            lookup.found(PythonNeed.TOOL, python, lines);
            lookup.also(PythonNeed.TOOL, otherwise(tools, python.version()));
            return lines;
        } catch (ToolUnavailable e) {
            lookup.failed(PythonNeed.TOOL, Answers.missed("Python " + asked.value(), e));
            return List.of(Answers.notFound(asked, "Python " + asked.value(), e, true));
        }
    }

    private List<Finding> uv(Finding asked, Lookup lookup) {
        try {
            ToolArchives uv = uvs.uv(asked.value());
            // Its archive holds no bin folder.
            String line = ToolLines.install("uv", uv, List.of("uv", "uvx"));
            List<Finding> lines = installed(asked, "uv", uv, "run.2-uv", line);
            lookup.found("uv", uv, lines);
            return lines;
        } catch (ToolUnavailable e) {
            lookup.failed("uv", Answers.missed(("uv " + asked.value()).strip(), e));
            return List.of(Answers.notFound(asked, ("uv " + asked.value()).strip(), e, true));
        }
    }

    // Asked for one patch, the project gets a newer one where the vendor keeps no older.
    private static String otherwise(List<Tool> tools, String version) {
        return PythonNeed.otherwise(
                tools.stream()
                        .filter(tool -> tool.key().equals(PythonNeed.TOOL))
                        .flatMap(tool -> tool.asks().stream())
                        .toList(),
                VersionRange.numbers(version));
    }

    private static List<Finding> installed(
            Finding asked, String name, ToolArchives tool, String key, String line) {
        String note = asked.note() + "; " + tool.said(name + " %s");
        return List.of(
                Answers.line(asked, asked.key(), tool.version(), note),
                Answers.line(asked, key, line, note));
    }
}
