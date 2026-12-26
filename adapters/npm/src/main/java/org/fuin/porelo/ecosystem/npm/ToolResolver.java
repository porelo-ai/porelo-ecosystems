package org.fuin.porelo.ecosystem.npm;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.ToolArchives;
import org.fuin.porelo.ecosystem.shared.ToolDownload;
import org.fuin.porelo.ecosystem.shared.ToolLines;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.VendorFetch;

/**
 * What a checkout asks, made exact: {@code Detect}'s answer with the image lines that install Node
 * and the package manager. What a vendor gives no usable answer for is unknown, saying what was
 * asked, and nothing stands in for it.
 */
final class ToolResolver {
    /** What {@code Detect} answers when an addon is compiled. */
    static final String COMPILER = "g++";

    private static final String FOLDER = "node";

    private final NodeDownloads nodes;
    private final ManagerDownloads managers;

    ToolResolver(VendorFetch fetch) {
        this.nodes = new NodeDownloads(fetch);
        this.managers = new ManagerDownloads(fetch);
    }

    /** Answers what replaces {@code findings}. */
    List<Finding> resolve(List<Finding> findings) {
        List<Finding> all = new ArrayList<>(findings);
        Optional<Finding> asked = find(findings, NodeNeed.KEY);
        if (asked.isEmpty()) {
            return List.copyOf(all);
        }
        Optional<ToolArchives> node = node(all, asked.get());
        // Without a Node nothing could install or run a package manager.
        node.ifPresent(
                its ->
                        find(findings, ManagerNeed.KEY)
                                .filter(m -> !m.value().equals(ManagerNeed.NPM))
                                .ifPresent(m -> manager(all, m, its.version())));
        return List.copyOf(all);
    }

    private Optional<ToolArchives> node(List<Finding> all, Finding asked) {
        ToolArchives found;
        try {
            found = nodes.node(asked.value());
        } catch (ToolUnavailable e) {
            notFound(all, asked, "Node " + asked.value(), e);
            return Optional.empty();
        }
        String note = found.said(taken("Node", asked.value(), found.version()));
        if (found.uneven()) {
            // The prompt shows a tool's note but no image line's.
            all.replaceAll(
                    f ->
                            f.equals(asked)
                                    ? Answers.line(f, f.key(), f.value(), f.note() + "; " + note)
                                    : f);
        }
        ToolLines.unpackedBy(found)
                .ifPresent(
                        name ->
                                all.add(
                                        Answers.line(
                                                asked,
                                                "package." + name,
                                                name,
                                                "unpacks Node's archive")));
        all.add(Answers.line(asked, "run.1-node", ToolLines.install(FOLDER, found), note));
        // The headers lie beside the Node installed, so node-gyp fetches none.
        find(all, "package." + COMPILER)
                .ifPresent(
                        addon ->
                                all.add(
                                        Answers.line(
                                                addon,
                                                "env.npm_config_nodedir",
                                                "/opt/" + FOLDER,
                                                "the headers an addon is compiled with")));
        return Optional.of(found);
    }

    private void manager(List<Finding> all, Finding asked, String node) {
        String[] parts = asked.value().split(" ", 2);
        String name = parts[0];
        String version = parts.length > 1 ? parts[1] : "";
        try {
            ToolDownload found = managers.manager(name, version, node);
            all.add(
                    Answers.line(
                            asked,
                            "run.2-" + name,
                            installed(name, found),
                            taken(name, version, found.version())));
        } catch (ToolUnavailable e) {
            notFound(all, asked, asked.value(), e);
        }
    }

    private static String taken(String tool, String asked, String version) {
        return tool
                + " "
                + version
                + (asked.replaceFirst("^v", "").equals(version)
                                ? ", as asked"
                                : ", the newest stable one "
                                        + (asked.isEmpty() ? "" : "for " + asked))
                        .stripTrailing();
    }

    // By Node's own npm: only it knows a package's commands and the binary of its platform. Forced,
    // as an npm asked for takes the place of the one linked there.
    private static String installed(String name, ToolDownload tool) {
        String archive = "/tmp/" + name + ".tgz";
        return "RUN set -eu; "
                + ToolLines.fetch(archive, tool)
                + (" npm install -g --force --no-audit --no-fund --prefix /usr/local %1$s;"
                                + " rm -rf %1$s /root/.npm")
                        .formatted(archive);
    }

    private static void notFound(
            List<Finding> all, Finding asked, String what, ToolUnavailable why) {
        all.replaceAll(f -> f.equals(asked) ? Answers.notFound(f, what, why, true) : f);
    }

    private static Optional<Finding> find(List<Finding> findings, String key) {
        return findings.stream().filter(f -> f.key().equals(key) && !f.unknown()).findFirst();
    }
}
