package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.apache.maven.model.Profile;
import org.fuin.porelo.ecosystem.shared.Place;
import org.jspecify.annotations.Nullable;

/**
 * What the person's settings say, each value with its line; no credential is held.
 *
 * @param localRepository the local repository as written, null when not set
 * @param mirrors the mirrors, in their order
 * @param servers each server by its id, with its line and what it sends
 * @param activeProfiles the profiles Maven would apply without asking, as Maven's own type
 * @param activeProfileIds the ids the settings name to activate a profile, there or in a pom
 * @param unknowns what depends on where the build runs
 * @param unread what Maven would fill in or refuse, and nothing here does
 * @param idleProfiles the profiles nothing in their own file activates, which another file can
 * @param proxies the active proxies
 * @param profileOrder every profile's id in the order Maven applies them, a later one's repository
 *     of the same id over an earlier one's
 */
record UserSettings(
        @Nullable String localRepository,
        List<Mirror> mirrors,
        Map<String, Server> servers,
        List<Profile> activeProfiles,
        List<String> activeProfileIds,
        List<SettingsCondition> unknowns,
        List<Unread> unread,
        List<Profile> idleProfiles,
        List<Proxy> proxies,
        List<String> profileOrder) {

    static final UserSettings NONE =
            new UserSettings(
                    null, List.of(), Map.of(), List.of(), List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of());

    /** A mirror as the settings write it. */
    record Mirror(
            String id, String url, String mirrorOf, String layouts, boolean blocked, Place place) {}

    /**
     * A value of the settings that cannot be taken as it is written.
     *
     * @param stops whether Maven stops on it, instead of filling it in where the build runs
     */
    record Unread(String what, String why, Place place, boolean stops) {}

    /** A server, by its place alone; nothing it sends. */
    record Server(Place place) {}

    /** A settings profile activated by something other than the settings themselves. */
    record SettingsCondition(String profile, String condition, Place place) {}

    /** A proxy the build goes through; of its credential only whether it has one is held. */
    record Proxy(
            String id,
            String protocol,
            String host,
            String port,
            String nonProxyHosts,
            boolean authenticated,
            Place place) {}

    /** These settings over a global file's: by id theirs give way, as Maven merges the two. */
    UserSettings over(UserSettings global) {
        Set<String> ids = new LinkedHashSet<>(activeProfileIds);
        ids.addAll(global.activeProfileIds);
        Map<String, Mirror> allMirrors = new LinkedHashMap<>();
        mirrors.forEach(m -> allMirrors.put(m.id(), m));
        global.mirrors.forEach(m -> allMirrors.putIfAbsent(m.id(), m));
        Map<String, Server> allServers = new LinkedHashMap<>(servers);
        global.servers.forEach(allServers::putIfAbsent);
        Map<String, Proxy> allProxies = new LinkedHashMap<>();
        proxies.forEach(p -> allProxies.put(p.id(), p));
        global.proxies.forEach(p -> allProxies.putIfAbsent(p.id(), p));
        // Two profiles of one id in a file both count, as Maven warns of them and reads both; a
        // global profile gives way to the person's of its id.
        List<Profile> allActive = new ArrayList<>(activeProfiles);
        List<Profile> allIdle = new ArrayList<>(idleProfiles);
        Set<String> mine = new LinkedHashSet<>();
        activeProfiles.forEach(p -> mine.add(p.getId()));
        idleProfiles.forEach(p -> mine.add(p.getId()));
        global.activeProfiles.stream()
                .filter(p -> !mine.contains(p.getId()))
                .forEach(allActive::add);
        global.idleProfiles.stream().filter(p -> !mine.contains(p.getId())).forEach(allIdle::add);
        // A file names an id for the other file's profile too, on any condition of that profile.
        for (String id : ids) {
            for (Iterator<Profile> idle = allIdle.iterator(); idle.hasNext(); ) {
                Profile profile = idle.next();
                if (id.equals(profile.getId())) {
                    idle.remove();
                    allActive.add(profile);
                }
            }
        }
        Set<String> activeIds = new LinkedHashSet<>();
        allActive.forEach(p -> activeIds.add(p.getId()));
        List<SettingsCondition> conditions = new ArrayList<>(unknowns);
        global.unknowns.stream().filter(c -> !mine.contains(c.profile())).forEach(conditions::add);
        conditions.removeIf(c -> activeIds.contains(c.profile()));
        List<Unread> allUnread = new ArrayList<>(unread);
        allUnread.addAll(global.unread);
        return new UserSettings(
                localRepository != null ? localRepository : global.localRepository,
                List.copyOf(allMirrors.values()),
                allServers,
                List.copyOf(allActive),
                List.copyOf(ids),
                conditions,
                allUnread,
                List.copyOf(allIdle),
                List.copyOf(allProxies.values()),
                Stream.concat(
                                profileOrder.stream(),
                                global.profileOrder.stream().filter(id -> !mine.contains(id)))
                        .toList());
    }
}
