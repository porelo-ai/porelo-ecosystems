package org.fuin.porelo.ecosystem.gradle;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What stands around each call of a script, as far as it says whether the call adds a repository.
 */
final class Surroundings {
    /**
     * What is said around a call.
     *
     * @param repositories whether it adds to repositories
     * @param publishes whether a build uploads there
     * @param conditional whether a condition decides about it
     * @param plugins whether plugins come from there
     */
    record Around(boolean repositories, boolean publishes, boolean conditional, boolean plugins) {
        /** Whether a build downloads from there. */
        boolean downloads() {
            return repositories && !publishes;
        }

        /** What a note says of the condition, or nothing. */
        String condition() {
            return conditional ? ", set under a condition" : "";
        }

        private Around with(String header) {
            return new Around(
                    repositories || REPOSITORIES.matcher(header).find(),
                    publishes || PUBLISHING.matcher(header).find(),
                    conditional || CONDITION.matcher(header).find(),
                    plugins || header.startsWith("pluginManagement"));
        }
    }

    private static final Pattern REPOSITORIES =
            Pattern.compile(
                    "(?:^|[.\\s])repositories(?:\\s*+\\([^)]{0,200}\\))?$"
                            // Added to it by a call, a loop or a function of the script's own.
                            + "|\\brepositories\\.(?:maven|ivy)$"
                            + "|\\brepositories\\b.{0,200}\\.(?:forEach|each|all|configureEach|with|apply)$"
                            + "|\\bRepositoryHandler\\.\\w++\\s*+\\(");
    private static final Pattern CALLED_ON = Pattern.compile("\\brepositories\\.$");
    private static final Pattern CONDITION = Pattern.compile("^(?:\\}\\s*+)?(?:if|else|when)\\b");
    // Where a build uploads to. A project whose name only sounds like it downloads as any other.
    private static final Pattern PUBLISHING =
            Pattern.compile(
                    "^(?:\\w++\\.)*?(?:publishing(?=$|[\\s.])|uploadArchives\\b)"
                            + "|\\bconfigure\\s*+\\(\\s*+[\"']?publishing[\"']?\\s*+\\)"
                            + "|\\bPublishingExtension\\b|[\"']uploadArchives[\"']|\\bmavenDeployer\\b"
                            + "|\\bnexus(?:Publishing|Staging)\\b");

    private static final Around NOTHING = new Around(false, false, false, false);

    private final Script script;
    // Each block adds its own header to what is known of the one around it.
    private final Map<Integer, Around> blocks = new HashMap<>();

    /**
     * Reads for one script.
     *
     * @param script the script
     */
    Surroundings(Script script) {
        this.script = script;
    }

    /** What stands around a place. */
    Around at(int offset) {
        Around around = of(script.block(offset));
        // In repositories.maven(...) no block says what the call adds to.
        String receiver = script.before(offset).strip();
        return CALLED_ON.matcher(receiver).find()
                ? around.with(receiver.substring(0, receiver.length() - 1))
                : around;
    }

    // Without recursion, since a broken file can open a block in every line.
    private Around of(int innermost) {
        Deque<Integer> unknown = new ArrayDeque<>();
        int block = innermost;
        while (block >= 0 && !blocks.containsKey(block)) {
            unknown.push(block);
            block = script.parent(block);
        }
        Around around = block < 0 ? NOTHING : blocks.getOrDefault(block, NOTHING);
        while (!unknown.isEmpty()) {
            int next = unknown.pop();
            around = around.with(script.header(next));
            blocks.put(next, around);
        }
        return around;
    }
}
