package org.fuin.porelo.ecosystem.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Resolution;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;

/**
 * Detect's tools while Resolve looks their versions up. What the project asks of each stays, and so
 * does what Detect already found wrong; one never looked up still says so in the answer.
 */
public final class Lookup {
    private final List<Tool> tools;

    /**
     * Starts from what Detect answered.
     *
     * @param detected its tools
     */
    public Lookup(List<Tool> detected) {
        this.tools = new ArrayList<>(detected);
    }

    /**
     * Takes the version chosen for a tool.
     *
     * @param key its key
     * @param version the version
     * @param added the findings the lookup added for it
     */
    public void found(String key, String version, List<Finding> added) {
        settled(is(key), version, "", added);
    }

    /**
     * Takes the archives found for a tool: the version of this machine's processor, on which the
     * task runs, or why there is none for it.
     *
     * @param key its key
     * @param archives what was found
     * @param added the findings the lookup added for it
     */
    public void found(String key, ToolArchives archives, List<Finding> added) {
        String version =
                archives.of(Processor.here()) instanceof ToolArchives.Found(ToolDownload tool)
                        ? tool.version()
                        : "";
        found(is(key), archives, version, added);
    }

    /**
     * The same for the tools one test names, whose version is said otherwise than the archive's.
     *
     * @param which which ones
     * @param archives what was found
     * @param version the version as the answer says it, such as a JDK's release
     * @param added the findings the lookup added for it
     */
    public void found(
            Predicate<Tool> which, ToolArchives archives, String version, List<Finding> added) {
        switch (archives.of(Processor.here())) {
            case ToolArchives.Found found -> settled(which, version, "", added);
            case ToolArchives.Missing(String why) -> settled(which, "", why, added);
        }
    }

    /**
     * Takes that a tool is not there, or in a version nobody knows.
     *
     * @param key its key
     * @param why why, for a person
     */
    public void failed(String key, String why) {
        settled(is(key), "", why, List.of());
    }

    /**
     * Adds what is otherwise than asked with a tool that is there.
     *
     * @param key its key
     * @param failure what is, or nothing
     */
    public void also(String key, String failure) {
        tools.replaceAll(
                tool ->
                        is(key).test(tool)
                                ? new Tool(
                                        tool.key(),
                                        tool.name(),
                                        tool.version(),
                                        Tools.both(tool.failure(), failure),
                                        tool.asks(),
                                        tool.findings())
                                : tool);
    }

    /**
     * Holds the version found against every place that asks.
     *
     * @param key the tool's key
     * @param meets whether a version meets an ask; true for one nobody can compare
     */
    public void checked(String key, BiPredicate<ToolAsk, String> meets) {
        tools.stream()
                .filter(is(key))
                .toList()
                .forEach(
                        tool ->
                                also(
                                        key,
                                        Tools.unmet(
                                                tool.asks(),
                                                tool.version(),
                                                ask -> meets.test(ask, tool.version()))));
    }

    /**
     * Takes what came of the lookup of the tools one test names.
     *
     * @param which which ones
     * @param version the version a task gets, or nothing
     * @param failure what is wrong, or nothing
     * @param added the findings the lookup added for it
     */
    public void settled(
            Predicate<Tool> which, String version, String failure, List<Finding> added) {
        tools.replaceAll(
                tool ->
                        which.test(tool)
                                ? new Tool(
                                        tool.key(),
                                        tool.name(),
                                        version,
                                        Tools.both(known(tool), failure),
                                        tool.asks(),
                                        Stream.concat(
                                                        tool.findings().stream(),
                                                        Tools.keys(added).stream())
                                                .distinct()
                                                .toList())
                                : tool);
    }

    /**
     * The answer: the findings, and the tools naming only those of them that are still there.
     *
     * @param findings what replaces Detect's findings
     * @return both
     */
    public Resolution answer(List<Finding> findings) {
        List<String> there = Tools.keys(findings);
        return new Resolution(
                findings,
                tools.stream()
                        .map(
                                tool ->
                                        new Tool(
                                                tool.key(),
                                                tool.name(),
                                                tool.version(),
                                                tool.failure(),
                                                tool.asks(),
                                                tool.findings().stream()
                                                        .filter(there::contains)
                                                        .toList()))
                        .toList());
    }

    /**
     * Picks the tools of one key.
     *
     * @param key the key
     * @return what picks them
     */
    public static Predicate<Tool> is(String key) {
        return tool -> tool.key().equals(key);
    }

    private static String known(Tool tool) {
        return tool.failure().equals(Tools.NOT_LOOKED_UP) ? "" : tool.failure();
    }
}
