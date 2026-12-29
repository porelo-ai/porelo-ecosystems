package org.fuin.porelo.ecosystem.shared;

import java.util.List;
import java.util.Optional;
import org.fuin.porelo.ecosystem.api.Finding;

/** Writes a value and its place as the contract takes them. */
public final class Answers {
    private Answers() {}

    /**
     * A value of the tools part.
     *
     * @param key its key
     * @param value its value
     * @param place where it stands
     * @param note what the person reads beside it
     * @return the finding
     */
    public static Finding tool(String key, String value, Place place, String note) {
        return finding(Finding.Part.TOOLS, key, value, place, false, note);
    }

    /**
     * A value of the rules part.
     *
     * @param key its key
     * @param value its value
     * @param place where it stands
     * @param note what the person reads beside it
     * @return the finding
     */
    public static Finding rule(String key, String value, Place place, String note) {
        return finding(Finding.Part.RULES, key, value, place, false, note);
    }

    /**
     * A value that could not be answered, with no value.
     *
     * @param part the part it belongs to
     * @param key its key
     * @param place where it is asked for
     * @param note why it is unknown
     * @return the finding
     */
    public static Finding unknown(Finding.Part part, String key, Place place, String note) {
        return finding(part, key, "", place, true, note);
    }

    /**
     * A package of the image, whose value is its name, so that two adapters asking for it agree.
     *
     * @param name the package's name
     * @param place where it is asked for
     * @param note what the person reads beside it
     * @return the finding
     */
    public static Finding imagePackage(String name, Place place, String note) {
        return tool("package." + name, name, place, note);
    }

    /**
     * The proposal that a task shows the program's window or pages.
     *
     * @param browser whether a browser shows them, or the program opens a window of its own
     * @param place where its sign stands, on line 0 where the file's presence is the sign
     * @param note what the person reads beside it
     * @return the finding
     */
    public static Finding view(boolean browser, Place place, String note) {
        return finding(Finding.Part.VIEW, "browser", String.valueOf(browser), place, false, note);
    }

    /**
     * The one proposal of an adapter: its first with a browser, which shows a window as well, else
     * its first.
     *
     * @param views what {@link #view} made, in the order read
     * @return it, or empty when there is none
     */
    public static Optional<Finding> oneView(List<Finding> views) {
        return views.stream()
                .filter(one -> one.value().equals("true"))
                .findFirst()
                .or(() -> views.stream().findFirst());
    }

    /**
     * A value of the tools part that follows from another finding and stands where that one does.
     *
     * @param at the finding it follows from
     * @param key its key
     * @param value its value
     * @param note what the person reads beside it
     * @return the finding
     */
    public static Finding line(Finding at, String key, String value, String note) {
        return new Finding(
                Finding.Part.TOOLS, key, value, at.file(), at.line(), at.origin(), false, note);
    }

    /**
     * A finding whose tool the vendor gave no usable answer for, saying what was asked and why.
     *
     * @param at the finding
     * @param asked what was asked
     * @param why why there is none
     * @param unknown whether the finding is left unknown, with no value
     * @return the finding in its place
     */
    public static Finding notFound(Finding at, String asked, ToolUnavailable why, boolean unknown) {
        return new Finding(
                at.part(),
                at.key(),
                unknown ? "" : at.value(),
                at.file(),
                at.line(),
                at.origin(),
                unknown || at.unknown(),
                at.note() + "; " + missed(asked, why));
    }

    /**
     * Says that a vendor gave no usable answer.
     *
     * @param asked what was asked
     * @param why why there is none
     * @return the sentence a person reads
     */
    public static String missed(String asked, ToolUnavailable why) {
        return asked + " was asked, and not found: " + why.getMessage();
    }

    private static Finding finding(
            Finding.Part part,
            String key,
            String value,
            Place place,
            boolean unknown,
            String note) {
        return new Finding(
                part,
                key,
                value,
                place.file(),
                place.file().isEmpty() ? 0 : place.line(),
                // Only the machine may have no file: the contract refuses any other without one.
                place.file().isEmpty() ? Finding.Origin.MACHINE : origin(place.origin()),
                unknown,
                note);
    }

    static Finding.Origin origin(Origin origin) {
        return switch (origin) {
            case YOURS -> Finding.Origin.YOURS;
            case CHECKOUT -> Finding.Origin.CHECKOUT;
            case MACHINE -> Finding.Origin.MACHINE;
        };
    }
}
