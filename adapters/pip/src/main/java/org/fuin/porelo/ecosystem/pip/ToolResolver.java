package org.fuin.porelo.ecosystem.pip;

import java.util.ArrayList;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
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

    /** Answers what replaces {@code findings}. */
    List<Finding> resolve(List<Finding> findings) {
        List<Finding> all = new ArrayList<>();
        for (Finding finding : findings) {
            switch (finding.key()) {
                case PythonNeed.VERSION -> all.addAll(python(finding));
                case ProjectTools.UV -> all.addAll(uv(finding));
                default -> all.add(finding);
            }
        }
        return List.copyOf(all);
    }

    private List<Finding> python(Finding asked) {
        try {
            ToolDownload python = pythons.python(VersionRange.of(asked.value()));
            return installed(
                    asked, "Python", python, "run.1-python", ToolLines.install("python", python));
        } catch (ToolUnavailable e) {
            return List.of(Answers.notFound(asked, "Python " + asked.value(), e, true));
        }
    }

    private List<Finding> uv(Finding asked) {
        try {
            ToolDownload uv = uvs.uv(asked.value());
            // Its archive holds no bin folder.
            String line = ToolLines.install("uv", uv, List.of("uv", "uvx"));
            return installed(asked, "uv", uv, "run.2-uv", line);
        } catch (ToolUnavailable e) {
            return List.of(Answers.notFound(asked, ("uv " + asked.value()).strip(), e, true));
        }
    }

    private static List<Finding> installed(
            Finding asked, String name, ToolDownload tool, String key, String line) {
        String note = asked.note() + "; " + name + " " + tool.version();
        return List.of(
                Answers.line(asked, asked.key(), tool.version(), note),
                Answers.line(asked, key, line, note));
    }
}
