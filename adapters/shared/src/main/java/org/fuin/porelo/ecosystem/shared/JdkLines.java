package org.fuin.porelo.ecosystem.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.fuin.porelo.ecosystem.api.Finding;

/**
 * The image lines of a JDK, under names two adapters that read one checkout can both write. Porelo
 * drops a key two of them give different values, so a line that unpacks a JDK reads alike from
 * every adapter, and which JDK a build finds first is a line of its own that one adapter writes.
 * Porelo runs the lines in the order of their keys: every JDK is there before one is linked.
 */
public final class JdkLines {
    private static final String LINE = "run.1-";
    private static final List<String> HOMES = List.of("JAVA_HOME", "JDK_HOME", "JRE_HOME");

    private static final int LONGEST_VERSION = 32;

    private JdkLines() {}

    /**
     * The folder under {@code /opt} of a vendor's newest JDK of a major version.
     *
     * @param vendor {@code Temurin} or {@code GraalVM}
     * @param major the major version
     * @return its name
     */
    public static String newest(String vendor, int major) {
        return prefix(vendor) + major;
    }

    /**
     * The folder under {@code /opt} of a JDK a checkout pins exactly.
     *
     * @param vendor {@code Temurin} or {@code GraalVM}
     * @param version its whole version
     * @return its name, never that of a vendor's newest
     */
    public static String pinned(String vendor, String version) {
        // What no folder's name holds, such as the + before a build number, becomes a dash.
        String plain =
                version.toLowerCase(Locale.ROOT)
                        .replaceAll("[^a-z0-9.]+", "-")
                        .replaceAll("[.-]*\\.[.-]*", ".")
                        .replaceAll("^[.-]+|[.-]+$", "");
        String whole = plain.matches("\\d*") ? plain + ".0" : plain;
        return prefix(vendor) + whole.substring(0, Math.min(whole.length(), LONGEST_VERSION));
    }

    private static String prefix(String vendor) {
        return vendor.equals("GraalVM") ? "graalvm-" : "java-";
    }

    /**
     * The line that unpacks a JDK and no more.
     *
     * @param at what asked for it
     * @param folder its folder
     * @param jdk its archive
     * @param note what the person reads beside it
     * @return the finding
     */
    public static Finding unpacked(Finding at, String folder, ToolDownload jdk, String note) {
        return Answers.line(at, LINE + folder, ToolLines.unpack(folder, jdk), note);
    }

    /**
     * What makes an unpacked JDK the one a build finds: its commands on the path and the variables
     * that name it. Written by one adapter only: Maven's where the root has a {@code pom.xml}.
     *
     * @param at what asked for it
     * @param folder its folder
     * @param note what the person reads beside it
     * @return the findings
     */
    public static List<Finding> home(Finding at, String folder, String note) {
        List<Finding> all = new ArrayList<>();
        all.add(Answers.line(at, LINE + "java-home", ToolLines.link(folder), note));
        HOMES.forEach(name -> all.add(Answers.line(at, "env." + name, "/opt/" + folder, note)));
        return all;
    }

    /**
     * The line that puts a JDK's commands on the path only where the image has none, for an adapter
     * beside the one that writes {@link #home}, which may not be installed or name no JDK.
     *
     * @param at what asked for it
     * @param folder its folder
     * @param note what the person reads beside it
     * @return the finding
     */
    public static Finding rest(Finding at, String folder, String note) {
        return Answers.line(at, LINE + "java-rest", ToolLines.linkMissing(folder), note);
    }

    /**
     * The line that adds a GraalVM beside the JDK already linked: only what that one lacks.
     *
     * @param at what asked for it
     * @param folder its folder
     * @param note what the person reads beside it
     * @return the finding
     */
    public static Finding beside(Finding at, String folder, String note) {
        return Answers.line(at, "run.2-" + folder, ToolLines.linkBeside(folder), note);
    }

    /**
     * Whether findings unpack a JDK.
     *
     * @param findings the findings
     * @return true when one does
     */
    public static boolean anyUnpacked(List<Finding> findings) {
        return findings.stream().anyMatch(f -> f.key().matches("run\\.1-(?:java|graalvm)-\\d.*"));
    }
}
