package org.fuin.porelo.ecosystem.shared;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The image lines that install one fetched tool, ordinary lines a person can read and change. */
public final class ToolLines {
    // The name stands unquoted in paths of lines that run as root.
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]*(?:\\.[a-z0-9-]+)*");
    private static final int LONGEST_NAME = 48;
    private static final Pattern PROGRAM =
            Pattern.compile("(?:[A-Za-z0-9_-][A-Za-z0-9._-]*/)*[A-Za-z0-9_-][A-Za-z0-9._-]*");

    private enum Form {
        TAR_GZ("tgz", ""),
        TAR_XZ("tar.xz", "xz-utils"),
        ZIP("zip", "unzip");

        private final String ending;
        private final String unpackedBy;

        Form(String ending, String unpackedBy) {
            this.ending = ending;
            this.unpackedBy = unpackedBy;
        }

        // One line unpacks whichever archive was fetched.
        static Form of(ToolSource tool) {
            List<Form> forms = tool.downloads().stream().map(Form::byName).distinct().toList();
            if (forms.size() > 1) {
                throw new ToolUnavailable("its archives are not packed alike");
            }
            return forms.getFirst();
        }

        private static Form byName(ToolDownload archive) {
            String url = archive.url().toLowerCase(Locale.ROOT);
            return url.endsWith(".zip") ? ZIP : url.endsWith(".tar.xz") ? TAR_XZ : TAR_GZ;
        }
    }

    private ToolLines() {}

    /**
     * The package that unpacks a tool's archive, which the image needs beside the line.
     *
     * @param tool its archive
     * @return the package, or empty for what every image unpacks
     */
    public static Optional<String> unpackedBy(ToolSource tool) {
        return Optional.of(Form.of(tool).unpackedBy).filter(name -> !name.isEmpty());
    }

    /**
     * A tool in its folder, with none of its commands on the path.
     *
     * @param folder the folder under {@code /opt} it goes into
     * @param tool its archive, whose one top folder is left away
     * @return the image line
     * @throws IllegalArgumentException when the name is no plain folder name
     */
    public static String unpack(String folder, ToolSource tool) {
        requireName(folder);
        Form form = Form.of(tool);
        String archive = "/tmp/" + folder + "." + form.ending;
        String start = "RUN set -eu; mkdir -p /opt/" + folder + "; " + fetch(archive, tool);
        return switch (form) {
            case TAR_GZ ->
                    start
                            + " tar xzf %s -C /opt/%s --strip-components=1; rm %s;"
                                    .formatted(archive, folder, archive);
            case TAR_XZ ->
                    start
                            + " tar xJf %s -C /opt/%s --strip-components=1 --no-same-owner; rm %s;"
                                    .formatted(archive, folder, archive);
            case ZIP ->
                    start
                            + (" unzip -q %1$s -d /tmp/%2$s; cp -a /tmp/%2$s/*/. /opt/%2$s/;"
                                            + " rm -r %1$s /tmp/%2$s;")
                                    .formatted(archive, folder);
        };
    }

    /**
     * What fetches a tool's file and checks it, to stand in a line that goes on with it. Where a
     * tool has one for each processor, the machine the image is built on takes its own, and one
     * without any ends the build before anything is fetched.
     *
     * @param file where it goes
     * @param tool the file
     * @return the commands, ending in a semicolon
     */
    public static String fetch(String file, ToolSource tool) {
        return switch (tool) {
            case ToolDownload one ->
                    "curl -fsSL -o %s '%s'; echo '%s  %s' | %s -c -;"
                            .formatted(file, one.url(), one.digest(), file, one.checkCommand());
            case ToolArchives each ->
                    ("case \"$(uname -m)\" in %1$s"
                                    + " *) echo \"no archive for the processor $(uname -m)\" >&2;"
                                    + " exit 1 ;; esac;"
                                    + " curl -fsSL -o %2$s \"$url\";"
                                    + " echo \"$sum  %2$s\" | \"$check\" -c -;")
                            .formatted(
                                    Arrays.stream(Processor.values())
                                            .map(one -> branch(one, each.of(one)))
                                            .collect(Collectors.joining(" ")),
                                    file);
        };
    }

    private static String branch(Processor processor, ToolArchives.Archive archive) {
        return processor.machine()
                + switch (archive) {
                    case ToolArchives.Found(ToolDownload tool) ->
                            ") url='%s'; sum='%s'; check=%s ;;"
                                    .formatted(tool.url(), tool.digest(), tool.checkCommand());
                    case ToolArchives.Missing(String why) ->
                            ") echo '%s' >&2; exit 1 ;;".formatted(why);
                };
    }

    /**
     * A tool whose commands go on the path, over what stands there of the same name.
     *
     * @param name the folder under {@code /opt} it goes into
     * @param tool its archive
     * @return the image line
     * @throws IllegalArgumentException when the name is no plain folder name
     */
    public static String install(String name, ToolSource tool) {
        return unpack(name, tool) + " " + linked(name);
    }

    /**
     * A tool whose archive holds its programs elsewhere than in {@code bin}, or more than belong on
     * the path.
     *
     * @param name the folder under {@code /opt} it goes into
     * @param tool its archive
     * @param programs the programs that go on the path, by their place in the folder
     * @return the image line
     * @throws IllegalArgumentException when a name is no plain one, or no program is named
     */
    public static String install(String name, ToolSource tool, List<String> programs) {
        if (programs.isEmpty()
                || !programs.stream().allMatch(one -> PROGRAM.matcher(one).matches())) {
            throw new IllegalArgumentException("no plain programs of a tool: " + programs);
        }
        return unpack(name, tool)
                + programs.stream()
                        .map(one -> "/opt/" + name + "/" + one)
                        .collect(Collectors.joining(" ", " ln -sf ", " /usr/local/bin/"));
    }

    /**
     * The commands of a tool already unpacked, put on the path over what stands there.
     *
     * @param folder its folder under {@code /opt}
     * @return the image line
     * @throws IllegalArgumentException when the name is no plain folder name
     */
    public static String link(String folder) {
        requireName(folder);
        return "RUN " + linked(folder);
    }

    /**
     * The commands of a tool already unpacked beside another: only what it adds to what the lines
     * before it linked goes on the path.
     *
     * @param folder its folder under {@code /opt}
     * @return the image line
     * @throws IllegalArgumentException when the name is no plain folder name
     */
    public static String linkBeside(String folder) {
        requireName(folder);
        return "RUN set -eu; for f in /opt/"
                + folder
                + "/bin/*; do [ -e /usr/local/bin/\"${f##*/}\" ] || [ -L /usr/local/bin/\"${f##*/}\" ]"
                + " || ln -s \"$f\" /usr/local/bin/;"
                + " done";
    }

    /**
     * The commands of a tool already unpacked, each only where the image has none of that name, a
     * distribution's among them.
     *
     * @param folder its folder under {@code /opt}
     * @return the image line
     * @throws IllegalArgumentException when the name is no plain folder name
     */
    public static String linkMissing(String folder) {
        requireName(folder);
        return "RUN set -eu; for f in /opt/"
                + folder
                + "/bin/*; do command -v \"${f##*/}\" >/dev/null"
                + " || [ -L /usr/local/bin/\"${f##*/}\" ] || ln -s \"$f\" /usr/local/bin/;"
                + " done";
    }

    /**
     * A tool that is one program, installed on the path under its name.
     *
     * @param name the program's name in {@code /usr/local/bin}
     * @param tool its binary
     * @return the image line
     * @throws IllegalArgumentException when the name is no plain program name
     */
    public static String installProgram(String name, ToolSource tool) {
        requireName(name);
        String file = "/tmp/" + name;
        return "RUN set -eu; "
                + fetch(file, tool)
                + " install -m 0755 %s /usr/local/bin/%s; rm %s;".formatted(file, name, file);
    }

    private static String linked(String folder) {
        return "ln -sf /opt/" + folder + "/bin/* /usr/local/bin/";
    }

    private static void requireName(String name) {
        if (name.length() > LONGEST_NAME || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("no plain name for a tool: " + name);
        }
    }
}
