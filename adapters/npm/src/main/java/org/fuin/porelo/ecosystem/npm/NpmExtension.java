package org.fuin.porelo.ecosystem.npm;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.Extension;
import org.fuin.porelo.ecosystem.api.Repository;

/**
 * What a project keeps for this adapter: the scopes each registry serves. A block that does not fit
 * is refused naming its key, never a value.
 */
final class NpmExtension {
    /** The repository that stands for the default registry. */
    static final String DEFAULT_NAME = "npm";

    static final String SCOPES = "scopes";

    /** A scope as npm names it. */
    static final String SCOPE = "@[A-Za-z0-9_~-][A-Za-z0-9._~-]*";

    private static final String KEY = "extensions.npm";

    private NpmExtension() {}

    /**
     * The scopes of each repository.
     *
     * @param extension the block as the project holds it
     * @param repositories the repositories the task reaches
     * @return the scopes by the repository's name; one not named is the default registry
     * @throws EcosystemRefused when the block holds what this adapter does not read
     */
    static Map<String, List<String>> scopes(Extension extension, List<Repository> repositories) {
        for (String key : extension.values().keySet()) {
            if (!key.equals(SCOPES)) {
                throw refused(KEY + "." + key, "is not a key this adapter reads");
            }
        }
        Object written = extension.values().get(SCOPES);
        if (written == null) {
            return Map.of();
        }
        if (!(written instanceof Map<?, ?> byName)) {
            throw refused(KEY + "." + SCOPES, "is not a mapping of repository names");
        }
        Set<String> names = repositories.stream().map(Repository::name).collect(Collectors.toSet());
        Map<String, List<String>> scopes = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : byName.entrySet()) {
            String name = String.valueOf(entry.getKey());
            String key = KEY + "." + SCOPES + "." + name;
            if (!names.contains(name)) {
                throw refused(key, "names no repository of the project");
            }
            if (!(entry.getValue() instanceof String text)
                    || !text.matches(SCOPE + "(," + SCOPE + ")*")) {
                throw refused(key, "is not a list of scopes such as @example,@other");
            }
            scopes.put(name, List.of(text.split(",")));
        }
        return scopes;
    }

    static EcosystemRefused refused(String key, String why) {
        return new EcosystemRefused(EcosystemRefused.Reason.UNREADABLE, key + " " + why);
    }
}
