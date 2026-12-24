package org.fuin.porelo.ecosystem.pip;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.shared.HostUrl;

/**
 * An address a file names, without the login, query and fragment it may hold.
 *
 * @param web whether it is asked by http or https, all a task's rules open
 * @param at its host and port as written, to tell addresses apart; it may be half of a login, so it
 *     is never answered
 * @param host its host, empty when it is none a task can open, such as one with a variable in it
 * @param url the address as a repository of Porelo's, empty when Porelo takes no such one
 * @param login whether a user or a password stands in it
 */
record WebAddress(
        boolean web, String at, Optional<String> host, Optional<String> url, boolean login) {
    private static final Pattern ADDRESS = Pattern.compile("(?i)(https?|ssh|git)://([^\\s\"'<>]+)");
    // As git writes an address by ssh, git@host:path; the start keeps a login in an address out.
    private static final Pattern BY_SSH =
            Pattern.compile("(?<![\\w.:/@-])[\\w.-]+@([\\w.-]+):(?![\\d/])[^\\s\"'<>]");
    private static final Pattern AUTHORITY_ENDS = Pattern.compile("[/?#]");
    private static final Pattern PATH_ENDS = Pattern.compile("[?#]");
    // What a task's network takes as a name to open.
    private static final Pattern HOST =
            Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+");
    private static final int LONGEST_HOST = 253;
    private static final String LOOPBACK = "127.0.0.1";

    /** Every address in a text. */
    static List<WebAddress> in(String text) {
        List<WebAddress> found = new ArrayList<>();
        Matcher address = ADDRESS.matcher(text);
        while (address.find()) {
            found.add(of(address.group(1).toLowerCase(Locale.ROOT), address.group(2)));
        }
        Matcher ssh = BY_SSH.matcher(text);
        while (ssh.find()) {
            found.add(
                    new WebAddress(false, ssh.group(1), Optional.empty(), Optional.empty(), true));
        }
        return found;
    }

    private static WebAddress of(String scheme, String rest) {
        String[] parts = split(rest, AUTHORITY_ENDS);
        // Up to the last @, as pip reads it: a password may hold one.
        int at = parts[0].lastIndexOf('@');
        String authority = parts[0].substring(at + 1);
        String start = scheme + "://" + authority;
        boolean web = scheme.startsWith("http");
        String path = split(parts[1], PATH_ENDS)[0];
        // A password with a slash in it cuts the login in two, and its user looks like the host.
        boolean cut = at < 0 && authority.contains(":") && path.contains("@");
        Optional<String> host =
                Optional.of(start)
                        .filter(text -> web && !cut)
                        .flatMap(HostUrl::parse)
                        .map(HostUrl::host)
                        .filter(name -> name.length() <= LONGEST_HOST)
                        .filter(name -> HOST.matcher(name).matches());
        // An @ in an index's path is a password with a slash in it, cut in two.
        boolean taken =
                host.isPresent()
                        && !path.contains("@")
                        && (scheme.equals("https") || host.get().equals(LOOPBACK));
        return new WebAddress(
                web,
                authority,
                host,
                taken ? HostUrl.parse(start + path).map(HostUrl::url) : Optional.empty(),
                at >= 0);
    }

    private static String[] split(String text, Pattern at) {
        Matcher end = at.matcher(text);
        int cut = end.find() ? end.start() : text.length();
        return new String[] {text.substring(0, cut), text.substring(cut)};
    }
}
