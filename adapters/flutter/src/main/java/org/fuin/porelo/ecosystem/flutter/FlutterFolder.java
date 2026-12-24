package org.fuin.porelo.ecosystem.flutter;

/** The image line that lets the task's ordinary user run the Flutter tool. */
final class FlutterFolder {
    /**
     * The tool replaces and rewrites files all over its folder, and asks git for its version there.
     * What its cache and git keep in folders is only ever replaced whole, so those files stay as
     * they are: each file touched is stored in the image a second time, and they are most of it.
     */
    static final String LINE =
            "RUN set -eu; git config --system --add safe.directory /opt/flutter; cd /opt/flutter;"
                    + " find . -type d -exec chmod a+rwx {} +;"
                    + " find . -type f ! -perm -004 -exec chmod a+r {} +;"
                    + " find . \\( -path './bin/cache/*/*' -o -path './.git/objects' \\) -prune"
                    + " -o -type f -exec chmod a+rw {} +";

    private FlutterFolder() {}
}
