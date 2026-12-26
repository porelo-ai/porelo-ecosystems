package org.fuin.porelo.ecosystem.maven;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.fuin.porelo.ecosystem.maven.JavaTokens.Kind;
import org.fuin.porelo.ecosystem.maven.JavaTokens.Token;

/**
 * The images one Java source starts containers from with Testcontainers: the literal, or the
 * constant of the same file, in {@code DockerImageName.parse(...)} and first in {@code new
 * <Name>Container(...)}.
 */
final class TestcontainersImages {
    /** An image and the line of its literal; without a name where it cannot be read. */
    record Image(String name, int line) {
        boolean unknown() {
            return name.isEmpty();
        }
    }

    /**
     * What one source says.
     *
     * @param mayStart whether it may start a container: it names Testcontainers, or makes a {@code
     *     <Name>Container} that may be built on it
     * @param images each place it starts a container from, once
     */
    record Source(boolean mayStart, Set<Image> images) {}

    private static final Token END = new Token(Kind.END, "", 0);
    private static final Pattern IMAGE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/:@-]*");
    // What older containers take in place of an image, such as new KafkaContainer("5.4.3").
    private static final Pattern ONLY_A_VERSION = Pattern.compile("\\d+(\\.[^/:@]*)?");
    private static final Set<String> TYPES = Set.of("class", "interface", "enum", "record");
    private static final Set<String> CHANGES =
            Set.of("withTag", "withDigest", "withRegistry", "withRepository");
    // Their argument names an image to compare with, which nothing pulls.
    private static final Set<String> COMPARES =
            Set.of("asCompatibleSubstituteFor", "isCompatibleWith", "assertCompatibleWith");

    private final List<Token> tokens;
    private final Map<String, String> imports = new HashMap<>();
    private final Set<String> changed = new HashSet<>();
    private final Set<String> ownTypes = new HashSet<>();
    private final Map<String, Image> constants = new HashMap<>();
    // Names two classes of the file each give a value of their own.
    private final Set<String> ambiguous = new HashSet<>();
    private final Set<Image> images = new LinkedHashSet<>();
    private String ownPackage = "";
    private boolean usesTestcontainers;

    private TestcontainersImages(List<Token> tokens) {
        this.tokens = tokens;
    }

    /** Reads one source. */
    static Source of(String source) {
        TestcontainersImages read = new TestcontainersImages(JavaTokens.of(source));
        read.readImports();
        if (read.usesTestcontainers) {
            read.readConstants();
            read.readPlaces();
        }
        return new Source(
                read.usesTestcontainers || read.makesAContainer(),
                Collections.unmodifiableSet(read.images));
    }

    private void readImports() {
        for (int i = 0; i < tokens.size(); i++) {
            // In an import, or before a class named in full.
            usesTestcontainers |=
                    at(i).names("org") && at(i + 1).is(".") && at(i + 2).names("testcontainers");
            if (at(i).names("package") && ownPackage.isEmpty()) {
                ownPackage = dotted(i + 1);
            } else if (at(i).names("import")) {
                String imported = dotted(at(i + 1).names("static") ? i + 2 : i + 1);
                imports.put(imported.substring(imported.lastIndexOf('.') + 1), imported);
            } else if (TYPES.contains(at(i).text()) && at(i + 1).kind() == Kind.NAME) {
                ownTypes.add(at(i + 1).text());
            } else if (at(i).kind() == Kind.NAME
                    && at(i + 1).is(".")
                    && CHANGES.contains(at(i + 2).text())) {
                changed.add(at(i).text());
            }
        }
    }

    private void readConstants() {
        boolean isStatic = false;
        boolean isFinal = false;
        for (int i = 0; i < tokens.size(); i++) {
            Token token = at(i);
            if (token.is(";") || token.is("{") || token.is("}")) {
                isStatic = false;
                isFinal = false;
            }
            isStatic |= token.names("static");
            isFinal |= token.names("final");
            if (isStatic && isFinal && (token.names("String") || token.names("DockerImageName"))) {
                readDeclared(i + 1);
            }
        }
    }

    // One type may declare several names, each with its value.
    private void readDeclared(int first) {
        for (int i = first; at(i).kind() == Kind.NAME && at(i + 1).is("="); ) {
            int end = endOf(i + 2);
            Image image = image(i + 2, end);
            Image before = constants.put(at(i).text(), image);
            if (before != null && !before.name().equals(image.name())) {
                ambiguous.add(at(i).text());
            }
            if (!at(end).is(",")) {
                return;
            }
            i = end + 1;
        }
    }

    private void readPlaces() {
        for (int i = 0; i < tokens.size(); i++) {
            if (COMPARES.contains(at(i).text()) && at(i + 1).is("(")) {
                i = closing(i + 1);
            } else if (parses(i)) {
                images.add(image(i, endOf(i)));
            } else if (at(i).names("new")) {
                readNew(i + 1);
            }
        }
    }

    private boolean makesAContainer() {
        for (int i = 0; i < tokens.size(); i++) {
            if (at(i).names("new") && isContainer(typeName(i + 1))) {
                return true;
            }
        }
        return false;
    }

    private boolean isContainer(int name) {
        String simple = at(name).text();
        return simple.endsWith("Container") && at(arguments(name)).is("(") && !isAnother(simple);
    }

    // The last part of a type's name, which may stand with its package.
    private int typeName(int type) {
        int name = type;
        while (at(name + 1).is(".")) {
            name += 2;
        }
        return name;
    }

    private int arguments(int name) {
        return at(name + 1).is("<") ? afterGenerics(name + 1) : name + 1;
    }

    private void readNew(int type) {
        int name = typeName(type);
        if (!isContainer(name)) {
            return;
        }
        int open = arguments(name);
        String simple = at(name).text();
        images.add(
                simple.endsWith("ComposeContainer")
                        ? new Image("", at(type).line())
                        : image(open + 1, endOf(open + 1)));
    }

    // Such as Spring's message listener containers, which stand beside Testcontainers in a test.
    private boolean isAnother(String simple) {
        String imported = imports.get(simple);
        if (imported == null || imported.contains("testcontainers")) {
            return false;
        }
        String[] own = ownPackage.split("\\.");
        return own.length < 2 || !imported.startsWith(own[0] + "." + own[1] + ".");
    }

    /** The image a whole expression stands for, unknown at its own line for any other. */
    private Image image(int written, int end) {
        Image unknown =
                new Image("", at(written).kind() == Kind.END ? lastLine() : at(written).line());
        int from = withoutQualifier(written, end);
        Token first = at(from);
        if (end == from + 1 && first.kind() == Kind.STRING) {
            boolean readable =
                    IMAGE.matcher(first.text()).matches()
                            && !ONLY_A_VERSION.matcher(first.text()).matches();
            return readable ? new Image(first.text(), first.line()) : unknown;
        }
        if (end == from + 1 && first.kind() == Kind.NAME) {
            return ambiguous.contains(first.text())
                    ? unknown
                    : constants.getOrDefault(first.text(), unknown);
        }
        if (!parses(from) || isChangedLater(written)) {
            return unknown;
        }
        int close = closing(from + 3);
        int after = close + 1;
        while (at(after).is(".") && COMPARES.contains(at(after + 1).text())) {
            after = closing(after + 2) + 1;
        }
        return after == end && endOf(from + 4) == close ? image(from + 4, close) : unknown;
    }

    // This file's own class before a constant, or the package before DockerImageName.
    private int withoutQualifier(int from, int end) {
        if (end == from + 3
                && at(from + 1).is(".")
                && (at(from).names("this") || ownTypes.contains(at(from).text()))) {
            return from + 2;
        }
        int i = from;
        while (at(i).kind() == Kind.NAME && !parses(i) && at(i + 1).is(".")) {
            i += 2;
        }
        return parses(i) ? i : from;
    }

    private boolean parses(int i) {
        return at(i).names("DockerImageName")
                && at(i + 1).is(".")
                && at(i + 2).names("parse")
                && at(i + 3).is("(");
    }

    private boolean isChangedLater(int from) {
        return at(from - 1).is("=") && changed.contains(at(from - 2).text());
    }

    // Where an expression ends: at a comma, a semicolon or the bracket around it.
    private int endOf(int from) {
        int i = from;
        while (i < tokens.size() && !isEnd(at(i))) {
            i = isOpen(at(i)) ? closing(i) + 1 : i + 1;
        }
        return Math.min(i, tokens.size());
    }

    private static boolean isEnd(Token token) {
        return token.is(",") || token.is(";") || isClose(token);
    }

    private int closing(int open) {
        int depth = 0;
        for (int i = open; i < tokens.size(); i++) {
            if (isOpen(at(i))) {
                depth++;
            } else if (isClose(at(i)) && --depth == 0) {
                return i;
            }
        }
        return tokens.size();
    }

    private static boolean isOpen(Token token) {
        return token.is("(") || token.is("{") || token.is("[");
    }

    private static boolean isClose(Token token) {
        return token.is(")") || token.is("}") || token.is("]");
    }

    private int afterGenerics(int open) {
        int depth = 0;
        for (int i = open; i < tokens.size(); i++) {
            if (at(i).is("<")) {
                depth++;
            } else if (at(i).is(">") && --depth == 0) {
                return i + 1;
            }
        }
        return tokens.size();
    }

    private String dotted(int from) {
        StringBuilder name = new StringBuilder();
        for (int i = from; i < tokens.size() && !at(i).is(";"); i++) {
            name.append(at(i).text());
        }
        return name.toString();
    }

    private int lastLine() {
        return tokens.get(tokens.size() - 1).line();
    }

    private Token at(int i) {
        return i >= 0 && i < tokens.size() ? tokens.get(i) : END;
    }
}
