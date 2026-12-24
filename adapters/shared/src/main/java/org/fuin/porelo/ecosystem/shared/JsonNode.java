package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** A value of a JSON text with the line it stands on: a checkout's file or a vendor's answer. */
public final class JsonNode {
    // Deeper than any file a tool writes, and far from what the stack holds.
    private static final int DEEPEST = 500;

    private final @Nullable Object value;
    private final int line;

    private JsonNode(@Nullable Object value, int line) {
        this.value = value;
        this.line = line;
    }

    /**
     * Reads a text. Of a name written twice the last counts, as in the tools that read such files.
     *
     * @param text the text
     * @return its value
     * @throws IOException when it is no JSON, saying the line and never what stands there
     */
    public static JsonNode parse(String text) throws IOException {
        return new Parser(text, false).whole();
    }

    /**
     * Reads a text in which no name stands twice in one object: which of the two a reader takes is
     * no answer.
     *
     * @param text the text
     * @return its value
     * @throws IOException when it is no such JSON, saying the line and never what stands there
     */
    public static JsonNode parseUnambiguous(String text) throws IOException {
        return new Parser(text, true).whole();
    }

    /**
     * The line it starts on.
     *
     * @return the line, counted from 1
     */
    public int line() {
        return line;
    }

    /**
     * What stands under a path of names.
     *
     * @param path the names
     * @return it, or empty when one of them is not there
     */
    public Optional<JsonNode> at(String... path) {
        JsonNode node = this;
        for (String name : path) {
            node = node.members().get(name);
            if (node == null) {
                return Optional.empty();
            }
        }
        return Optional.of(node);
    }

    /**
     * The members of an object.
     *
     * @return them by name, in the order of the text; none when it is no object
     */
    @SuppressWarnings("unchecked")
    public Map<String, JsonNode> members() {
        return value instanceof Map<?, ?> map ? (Map<String, JsonNode>) map : Map.of();
    }

    /**
     * The items of an array.
     *
     * @return them; none when it is no array
     */
    @SuppressWarnings("unchecked")
    public List<JsonNode> items() {
        return value instanceof List<?> list ? (List<JsonNode>) list : List.of();
    }

    /**
     * Whether it is an array, an empty one too.
     *
     * @return true when so
     */
    public boolean isArray() {
        return value instanceof List<?>;
    }

    /**
     * Whether it is an object, an empty one too.
     *
     * @return true when so
     */
    public boolean isObject() {
        return value instanceof Map<?, ?>;
    }

    /**
     * The text of a string.
     *
     * @return it, or empty when it is no string
     */
    public Optional<String> text() {
        return value instanceof String text ? Optional.of(text) : Optional.empty();
    }

    /**
     * Whether it is {@code true}.
     *
     * @return true when so
     */
    public boolean isTrue() {
        return Boolean.TRUE.equals(value);
    }

    private static final class Parser {
        private static final Pattern NUMBER =
                Pattern.compile("-?(?:0|[1-9][0-9]*+)(?:\\.[0-9]++)?(?:[eE][+-]?[0-9]++)?");

        private final String text;
        private final boolean eachNameOnce;
        private int at;
        private int line = 1;

        private Parser(String text, boolean eachNameOnce) {
            this.text = text;
            this.eachNameOnce = eachNameOnce;
        }

        private JsonNode whole() throws IOException {
            JsonNode node = value(0);
            blanks();
            if (at < text.length()) {
                throw broken();
            }
            return node;
        }

        private JsonNode value(int depth) throws IOException {
            blanks();
            if (depth > DEEPEST || at >= text.length()) {
                throw broken();
            }
            int start = line;
            char c = text.charAt(at);
            return switch (c) {
                case '{' -> new JsonNode(object(depth), start);
                case '[' -> new JsonNode(array(depth), start);
                case '"' -> new JsonNode(string(), start);
                case 't' -> new JsonNode(word("true", Boolean.TRUE), start);
                case 'f' -> new JsonNode(word("false", Boolean.FALSE), start);
                case 'n' -> new JsonNode(word("null", null), start);
                default -> new JsonNode(number(), start);
            };
        }

        private Map<String, JsonNode> object(int depth) throws IOException {
            Map<String, JsonNode> members = new LinkedHashMap<>();
            at++;
            if (ends('}')) {
                return members;
            }
            do {
                blanks();
                if (at >= text.length() || text.charAt(at) != '"') {
                    throw broken();
                }
                String name = string();
                blanks();
                if (at >= text.length() || text.charAt(at++) != ':') {
                    throw broken();
                }
                JsonNode before = members.put(name, value(depth + 1));
                if (before != null && eachNameOnce) {
                    throw broken();
                }
            } while (goesOn('}'));
            return members;
        }

        private List<JsonNode> array(int depth) throws IOException {
            List<JsonNode> items = new ArrayList<>();
            at++;
            if (ends(']')) {
                return items;
            }
            do {
                items.add(value(depth + 1));
            } while (goesOn(']'));
            return items;
        }

        private boolean ends(char end) {
            blanks();
            if (at < text.length() && text.charAt(at) == end) {
                at++;
                return true;
            }
            return false;
        }

        private boolean goesOn(char end) throws IOException {
            if (ends(end)) {
                return false;
            }
            if (at >= text.length() || text.charAt(at++) != ',') {
                throw broken();
            }
            return true;
        }

        private String string() throws IOException {
            int start = ++at;
            StringBuilder unescaped = null;
            while (at < text.length()) {
                char c = text.charAt(at);
                if (c == '"') {
                    String rest = text.substring(start, at++);
                    return unescaped == null ? rest : unescaped.append(rest).toString();
                }
                if (c < ' ') {
                    throw broken();
                }
                if (c == '\\') {
                    unescaped = unescaped == null ? new StringBuilder() : unescaped;
                    unescaped.append(text, start, at);
                    unescaped.append(escape());
                    start = at;
                } else {
                    at++;
                }
            }
            throw broken();
        }

        private char escape() throws IOException {
            if (at + 1 >= text.length()) {
                throw broken();
            }
            char c = text.charAt(at + 1);
            at += 2;
            return switch (c) {
                case '"', '\\', '/' -> c;
                case 'b' -> '\b';
                case 'f' -> '\f';
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 'u' -> unicode();
                default -> throw broken();
            };
        }

        private char unicode() throws IOException {
            int code = 0;
            for (int i = 0; i < 4; i++) {
                int digit = at < text.length() ? Character.digit(text.charAt(at++), 16) : -1;
                if (digit < 0) {
                    throw broken();
                }
                code = code * 16 + digit;
            }
            return (char) code;
        }

        private @Nullable Object word(String word, @Nullable Object meant) throws IOException {
            if (!text.startsWith(word, at)) {
                throw broken();
            }
            at += word.length();
            return meant;
        }

        // Kept as a number no reader asks for: what is read are names and versions.
        private Double number() throws IOException {
            int start = at;
            while (at < text.length() && "+-.0123456789eE".indexOf(text.charAt(at)) >= 0) {
                at++;
            }
            String number = text.substring(start, at);
            if (!NUMBER.matcher(number).matches()) {
                throw broken();
            }
            return Double.valueOf(number);
        }

        private void blanks() {
            while (at < text.length() && " \t\r\n".indexOf(text.charAt(at)) >= 0) {
                if (text.charAt(at) == '\n') {
                    line++;
                }
                at++;
            }
        }

        private IOException broken() {
            return new IOException("no JSON from line " + line + " on");
        }
    }
}
