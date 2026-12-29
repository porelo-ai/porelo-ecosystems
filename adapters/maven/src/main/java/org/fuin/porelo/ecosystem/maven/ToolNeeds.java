package org.fuin.porelo.ecosystem.maven;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.apache.maven.model.Model;
import org.apache.maven.model.Profile;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.shared.Origin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.UnknownValue;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.jspecify.annotations.Nullable;

/** What a task's image must hold and how much memory the build asks, from the effective models. */
final class ToolNeeds {
    /** The key of GraalVM among the tools. */
    static final String GRAALVM = "graalvm";

    private static final Place NOTHING_ASKED = new Place("pom.xml", 0, Origin.CHECKOUT);

    // One list for what every reader leaves out, so its notes keep the order the models are read
    // in.
    private final LeftOut leftOut = new LeftOut();
    private final SystemPackages systemPackages;
    private final CheckoutFiles checkoutFiles;
    private final JavaUse java = new JavaUse();
    private final MavenVersion maven;
    private final ShfmtUse shfmt = new ShfmtUse(leftOut);
    private final JdkPins jdkPins = new JdkPins(leftOut);
    private final TestMemory testMemory = new TestMemory();

    ToolNeeds(Path checkout) {
        this.systemPackages = new SystemPackages(checkout, leftOut);
        this.checkoutFiles = new CheckoutFiles(checkout);
        this.maven = new MavenVersion(checkoutFiles.maven());
    }

    /** Takes in one pom's effective model, and what its parents' profiles left off hold. */
    void read(Model model, List<Profile> parentsLeftOff, Places places) {
        // The order of these calls is the order of the notes left out: profiles left off come last.
        java.read(model, places);
        maven.read(model, places);
        systemPackages.read(model, places);
        shfmt.read(model, places);
        jdkPins.read(model, places);
        systemPackages.readProfilesLeftOff(model, parentsLeftOff, places);
        testMemory.read(model, places);
    }

    /**
     * The tools of the answer, before any is looked up.
     *
     * @param findings what {@link #findings} answered
     */
    List<Tool> tools(List<Finding> findings) {
        List<Tool> all = new ArrayList<>();
        all.add(java.tool(jdkOf(findings), jdkPins.asks()));
        all.add(
                maven.tool(
                        checkoutFiles.maven(),
                        checkoutFiles.wrapperRuns(),
                        checkoutFiles.wrapperPackages()));
        if (systemPackages.nativeBuild() != null || !jdkPins.graalvm().isEmpty()) {
            all.add(
                    Tools.tool(
                            GRAALVM,
                            "GraalVM",
                            "",
                            Tools.NOT_LOOKED_UP,
                            jdkPins.graalvm(),
                            List.of()));
        }
        shfmt.tool().ifPresent(all::add);
        return all;
    }

    private static List<Finding> jdkOf(List<Finding> findings) {
        return findings.stream()
                .filter(one -> one.key().equals(JavaUse.KEY) || ToolResolver.isJdkPackage(one))
                .toList();
    }

    /** What a build may need that the answer leaves out, once for each place it stands. */
    List<Unplaced> unplaced() {
        return leftOut.all();
    }

    /**
     * What was found, with Maven's version and a JDK always named: a pom means a Maven, which runs
     * on a JDK.
     *
     * @param unread the first pom or parent that went unread, which may ask for a version; null
     *     when every one was read
     */
    List<Finding> findings(@Nullable UnknownValue unread) {
        Place unreadAt = unread == null ? NOTHING_ASKED : unread.place();
        List<Finding> all = new ArrayList<>(jdkPins.findings());
        Finding nativeBuild = systemPackages.nativeBuild();
        if (nativeBuild != null) {
            all.add(nativeBuild);
        }
        all.addAll(java.findings(unread, unreadAt, NOTHING_ASKED));
        Finding mavenAsked = maven.asked(unreadAt, unread == null);
        all.add(mavenAsked);
        if (checkoutFiles.wrapperRuns()) {
            all.addAll(checkoutFiles.wrapperPackages());
        } else {
            all.add(maven.imagePackage(mavenAsked));
        }
        all.addAll(systemPackages.packages());
        Finding shfmtUsed = shfmt.finding();
        if (shfmtUsed != null) {
            all.add(shfmtUsed);
        }
        all.addAll(checkoutFiles.findings());
        Finding tests = testMemory.finding();
        if (tests != null) {
            all.add(tests);
        }
        return all;
    }
}
