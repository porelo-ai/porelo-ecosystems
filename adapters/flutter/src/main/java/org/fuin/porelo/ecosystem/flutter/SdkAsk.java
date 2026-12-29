package org.fuin.porelo.ecosystem.flutter;

import java.util.ArrayList;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.Tools;
import org.fuin.porelo.ecosystem.shared.Unplaced;
import org.jspecify.annotations.Nullable;

/** What a checkout's files ask of one SDK, each constraint with its place, and what meets all. */
final class SdkAsk {
    private record Constraint(SdkRange range, Place place) {}

    private static final String NO_VERSION = "no version constraint stands here";

    private final String key;
    private final List<ToolAsk> asks = new ArrayList<>();
    private final List<Constraint> constraints = new ArrayList<>();
    private final List<Place> withoutVersion = new ArrayList<>();
    private @Nullable Finding unreadable;

    SdkAsk(String key) {
        this.key = key;
    }

    /**
     * Takes what a line asks.
     *
     * @param written as the file writes it, empty when it only needs the SDK
     */
    void add(SdkRange range, Place place, String written) {
        asks.addAll(Tools.ask(written, place).stream().toList());
        constraints.add(new Constraint(range, place));
    }

    /** Keeps a line whose text is no constraint, such as a template's: it narrows no other. */
    void addWithoutVersion(Place place, String written) {
        asks.addAll(Tools.ask(written, place).stream().toList());
        withoutVersion.add(place);
    }

    /** Keeps the first pin that cannot be read: what it allows is never guessed. */
    void unreadable(Place place, String note, String written) {
        asks.addAll(Tools.ask(written, place).stream().toList());
        if (unreadable == null) {
            unreadable = Answers.unknown(Finding.Part.TOOLS, key, place, note);
        }
    }

    /** Every place that asks, each as it writes it. */
    List<ToolAsk> asks() {
        return List.copyOf(asks);
    }

    boolean isEmpty() {
        return constraints.isEmpty() && withoutVersion.isEmpty() && unreadable == null;
    }

    /** The lines left out of the answer, where others give one. */
    List<Unplaced> leftOut() {
        return constraints.isEmpty()
                ? List.of()
                : withoutVersion.stream()
                        .map(at -> Unplaced.remark(NO_VERSION + ", so it is left out", at))
                        .toList();
    }

    /**
     * What meets every constraint, at the line that narrows it most, or an unknown when nothing
     * does. Something must have been asked.
     */
    Finding finding(String note) {
        if (unreadable != null) {
            return unreadable;
        }
        if (constraints.isEmpty()) {
            return Answers.unknown(Finding.Part.TOOLS, key, withoutVersion.getFirst(), NO_VERSION);
        }
        SdkRange all = SdkRange.ANY;
        Constraint latest = constraints.getFirst();
        Constraint earliest = latest;
        for (Constraint one : constraints) {
            all = all.and(one.range());
            latest = latest.range().startsBefore(one.range()) ? one : latest;
            earliest = one.range().endsBefore(earliest.range()) ? one : earliest;
        }
        if (all.isEmpty()) {
            return contradiction(earliest, latest);
        }
        SdkRange allowed = all;
        Place narrowest =
                constraints.stream()
                        .filter(one -> one.range().equals(allowed))
                        .findFirst()
                        .orElse(latest)
                        .place();
        return Answers.tool(key, allowed.toString(), narrowest, note);
    }

    private Finding contradiction(Constraint earliest, Constraint latest) {
        Place other = latest.place();
        return Answers.unknown(
                Finding.Part.TOOLS,
                key,
                earliest.place(),
                earliest.equals(latest)
                        ? "no version meets " + earliest.range()
                        : "no version meets both "
                                + earliest.range()
                                + " here and "
                                + latest.range()
                                + " at "
                                + other.file()
                                + ":"
                                + other.line());
    }
}
