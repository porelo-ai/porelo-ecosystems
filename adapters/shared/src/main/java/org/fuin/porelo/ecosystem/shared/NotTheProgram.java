package org.fuin.porelo.ecosystem.shared;

import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;

/** The folders whose window or page is not the program's own: examples, tests and documentation. */
public final class NotTheProgram {
    private static final Pattern NAME =
            Pattern.compile(
                    ".*(?:example|sample|demo).*|(?:.*[_-])?tests?(?:[_-].*)?|__tests__|testing"
                            + "|e2e|fixtures?|docs?|benchmarks?|tutorials?",
                    Pattern.CASE_INSENSITIVE);

    private NotTheProgram() {}

    /**
     * Whether a folder is such a one or lies in one.
     *
     * @param checkout the checkout, whose own name says nothing
     * @param folder a folder in it
     * @return true when so
     */
    public static boolean holds(Path checkout, Path folder) {
        return StreamSupport.stream(checkout.relativize(folder).spliterator(), false)
                .anyMatch(NotTheProgram::isName);
    }

    /**
     * Whether a folder of this name is such a one.
     *
     * @param name the folder's name alone
     * @return true when so
     */
    public static boolean isName(Path name) {
        return NAME.matcher(name.toString()).matches();
    }
}
