package org.fuin.porelo.ecosystem.pip;

import java.util.List;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Repository;

/** The {@code pip.conf} a task's pip needs so that it reaches its indexes through the broker. */
final class PipConf {
    private static final String PATH = ".config/pip/pip.conf";

    private PipConf() {}

    /** No credential stands in it: the broker adds that, so the file needs no guarding. */
    static List<File> of(List<Repository> repositories) {
        if (repositories.isEmpty()) {
            return List.of();
        }
        StringBuilder index = new StringBuilder();
        StringBuilder extra = new StringBuilder();
        for (Repository repository : repositories) {
            String name = repository.name();
            String url = repository.url();
            if (name.endsWith(IndexHosts.BELOW)) {
                url += (url.endsWith("/") ? "" : "/") + "simple/";
                name = name.substring(0, name.length() - IndexHosts.BELOW.length());
            }
            if (name.equals(IndexHosts.INDEX)) {
                index.append("index-url = ").append(url).append('\n');
            } else {
                extra.append("    ").append(url).append('\n');
            }
        }
        if (!extra.isEmpty()) {
            extra.insert(0, "extra-index-url =\n");
        }
        return List.of(new File(PATH, "[global]\n" + index + extra, false));
    }
}
