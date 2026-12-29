package org.fuin.porelo.ecosystem.shared;

/**
 * Something seen that the answer cannot take into account.
 *
 * @param note what it is and what it means
 * @param place where it was seen
 * @param failure whether a file could not be read, or the build needs what a task will not have;
 *     false for a remark
 */
public record Unplaced(String note, Place place, boolean failure) {
    /**
     * What was read and only cannot be told, or is left to the person.
     *
     * @param note what it is and what it means
     * @param place where it was seen
     * @return the remark
     */
    public static Unplaced remark(String note, Place place) {
        return new Unplaced(note, place, false);
    }

    /**
     * A file not read, or something the build needs and a task will not have.
     *
     * @param note what it is and what it means
     * @param place where it was seen
     * @return the failure
     */
    public static Unplaced failure(String note, Place place) {
        return new Unplaced(note, place, true);
    }
}
