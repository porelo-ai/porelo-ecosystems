package org.fuin.porelo.ecosystem.npm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.HostUrl;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.RepositoryRedirects;

/** What an installation reaches, gathered while the files are read: each host and key once. */
final class Reached {
    // The host of an address as git also takes it: git@github.com:owner/repository.git.
    private static final Pattern SCP = Pattern.compile("[\\w.-]+@([\\w.-]+):(?!//).*");

    // What a project's file takes as a host; one name it does not take refuses the whole draft.
    private static final Pattern DOMAIN =
            Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+");

    /** The hosts that answer a package's archive by a redirect, as each did when asked for one. */
    private static final Map<String, List<String>> REDIRECTS =
            Map.of(
                    "github.com",
                    List.of("codeload.github.com"),
                    // Each archive from another host below this one.
                    "pkgs.dev.azure.com",
                    List.of("vsblob.vsassets.io"));

    private final Map<String, Finding> hosts = new LinkedHashMap<>();
    private final Map<String, Finding> others = new LinkedHashMap<>();
    private final Set<Unplaced> notes = new LinkedHashSet<>();

    /** The findings, hosts first, as they were met. */
    List<Finding> findings() {
        return Stream.concat(hosts.values().stream(), others.values().stream()).toList();
    }

    List<Unplaced> notes() {
        return List.copyOf(notes);
    }

    /** Says what the person should know, and nothing stands in the build's way for. */
    void remark(Place at, String text) {
        notes.add(new Unplaced(at.file(), at.line(), text, false));
    }

    /** Names a file that was not read, or what the installation needs and a task will not have. */
    void failure(Place at, String text) {
        notes.add(new Unplaced(at.file(), at.line(), text, true));
    }

    /** Takes a finding that is no host; the first under a key stands. */
    void add(Finding finding) {
        others.putIfAbsent(finding.key(), finding);
    }

    /** Names a host, and those it redirects to. */
    void host(String host, Place at, String note) {
        if (!DOMAIN.matcher(host).matches()) {
            add(
                    Answers.unknown(
                            Finding.Part.RULES,
                            "unknown.host." + host,
                            at,
                            note
                                    + " is at "
                                    + host
                                    + ", which is no full host name a task could be let reach"));
            return;
        }
        hosts.putIfAbsent(host, Answers.rule("host." + host, host, at, note));
        List<String> targets = new ArrayList<>(RepositoryRedirects.of(host));
        targets.addAll(REDIRECTS.getOrDefault(host, List.of()));
        for (String target : targets) {
            hosts.putIfAbsent(
                    target,
                    Answers.rule(
                            "host." + target, target, at, host + " redirects to it, for " + note));
        }
    }

    /**
     * Names the host of an address, or says that it holds none.
     *
     * @return the address without what may be secret, or empty when it is no plain one
     */
    Optional<HostUrl> address(String written, Place at, String note) {
        Optional<HostUrl> url = HostUrl.parse(written);
        Matcher scp = SCP.matcher(written.strip());
        if (url.isPresent()) {
            host(url.get().host(), at, note);
        } else if (scp.matches()) {
            host(scp.group(1).toLowerCase(Locale.ROOT), at, note);
        } else if (!HostUrl.isLocalFile(written)) {
            // Such as ${REGISTRY}. What is written may hold a password, so it is not repeated.
            add(
                    Answers.unknown(
                            Finding.Part.RULES,
                            "unknown.host." + at.file() + ":" + at.line(),
                            at,
                            note + " is set to what is no plain address"));
        }
        return url;
    }
}
