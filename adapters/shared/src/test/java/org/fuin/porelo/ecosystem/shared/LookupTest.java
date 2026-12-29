package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Tool;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.junit.jupiter.api.Test;

/** Harm prevented: a tool that is not there reads as set up, or what the project asks is lost. */
class LookupTest {
    private static final Place AT = new Place("package.json", 3, Origin.CHECKOUT);
    private static final Finding LIBRARY = Answers.imagePackage("libatomic1", AT, "needed");
    private static final Finding LINE = Answers.tool("run.1-node", "RUN x", AT, "Node");
    private static final List<ToolAsk> ASKS = Tools.ask(">=18", AT).stream().toList();

    private static Tool detected(String failure) {
        return Tools.tool("node", "Node", "", failure, ASKS, List.of(LIBRARY));
    }

    private static Tool after(Lookup lookup, Finding... findings) {
        return lookup.answer(List.of(findings)).tools().getFirst();
    }

    @Test
    void aVersionFoundTakesThePlaceOfNotLookedUpAndTheAskStays() {
        Lookup lookup = new Lookup(List.of(detected(Tools.NOT_LOOKED_UP)));

        lookup.found("node", "24.1.0", List.of(LINE));

        assertThat(after(lookup, LIBRARY, LINE))
                .isEqualTo(
                        new Tool(
                                "node",
                                "Node",
                                "24.1.0",
                                "",
                                ASKS,
                                List.of("package.libatomic1", "run.1-node")));
    }

    @Test
    void whatDetectFoundWrongStaysBesideTheVersionFound() {
        Lookup lookup = new Lookup(List.of(detected("a pin is not read")));

        lookup.found("node", "24.1.0", List.of(LINE));

        assertThat(after(lookup, LIBRARY, LINE))
                .extracting(Tool::version, Tool::failure)
                .containsExactly("24.1.0", "a pin is not read");
    }

    @Test
    void aToolNobodyLookedUpStillSaysSo() {
        assertThat(after(new Lookup(List.of(detected(Tools.NOT_LOOKED_UP))), LIBRARY).failure())
                .isEqualTo(Tools.NOT_LOOKED_UP);
    }

    @Test
    void aFindingThatIsGoneOrUnknownSetsNothingUp() {
        Lookup lookup = new Lookup(List.of(detected(Tools.NOT_LOOKED_UP)));
        lookup.failed("node", "offline");

        Finding unknown =
                Answers.unknown(Finding.Part.TOOLS, "package.libatomic1", AT, "not found");

        assertThat(after(lookup, unknown).findings()).as("an unknown one").isEmpty();
        assertThat(after(lookup).findings()).as("one replaced").isEmpty();
    }

    @Test
    void anArchiveMissingForThisProcessorIsAFailureAndForTheOtherNone() {
        ToolArchives.Archive there =
                new ToolArchives.Found(
                        new ToolDownload(
                                "24.1.0",
                                "https://nodejs.org/n.tar.xz",
                                "a".repeat(64),
                                Set.of("nodejs.org")));
        ToolArchives.Archive missing = new ToolArchives.Missing("no archive");
        boolean arm = Processor.here() == Processor.ARM64;
        Lookup here = new Lookup(List.of(detected(Tools.NOT_LOOKED_UP)));
        Lookup other = new Lookup(List.of(detected(Tools.NOT_LOOKED_UP)));

        here.found(
                "node",
                arm ? new ToolArchives(there, missing) : new ToolArchives(missing, there),
                List.of());
        other.found(
                "node",
                arm ? new ToolArchives(missing, there) : new ToolArchives(there, missing),
                List.of());

        assertThat(after(here))
                .extracting(Tool::version, Tool::failure)
                .containsExactly("", "no archive");
        assertThat(after(other))
                .extracting(Tool::version, Tool::failure)
                .containsExactly("24.1.0", "");
    }

    @Test
    void anAskNeedsAValueAndAFile() {
        assertThat(Tools.ask(" ", AT)).as("no version").isEmpty();
        assertThat(Tools.ask("24", new Place("", 0, Origin.MACHINE))).as("no file").isEmpty();
    }

    @Test
    void anAskTheVersionFoundDoesNotMeetIsAFailureWithItsPlace() {
        Lookup lookup = new Lookup(List.of(detected(Tools.NOT_LOOKED_UP)));
        lookup.checked("node", (ask, version) -> false);
        assertThat(after(lookup).failure()).as("no version yet").isEqualTo(Tools.NOT_LOOKED_UP);

        lookup.found("node", "24.1.0", List.of());
        lookup.checked("node", (ask, version) -> true);
        assertThat(after(lookup).failure()).as("met").isEmpty();

        lookup.checked("node", (ask, version) -> false);
        assertThat(after(lookup))
                .extracting(Tool::version, Tool::failure)
                .containsExactly(
                        "24.1.0",
                        after(lookup).asks().getFirst().value()
                                + " is asked in "
                                + after(lookup).asks().getFirst().file()
                                + ":"
                                + after(lookup).asks().getFirst().line()
                                + ", which 24.1.0 does not meet");
    }
}
