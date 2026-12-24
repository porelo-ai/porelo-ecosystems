package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.DumperOptions.ScalarStyle;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

/** A YAML text as its nodes, each with the line it stands on. */
public final class YamlText {
    private static final int MOST_ALIASES = 50;

    private final String text;
    private final int[] lineStarts;
    private final @Nullable Node root;

    private YamlText(String text, @Nullable Node root) {
        this.text = text;
        this.root = root;
        List<Integer> starts = new ArrayList<>(List.of(0));
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
            starts.add(i + 1);
        }
        lineStarts = starts.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Reads a text.
     *
     * @param text the text, already bounded by who read it
     * @return its nodes
     * @throws IOException when it is no YAML, never saying what stands there
     */
    public static YamlText parse(String text) throws IOException {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(Math.max(text.length(), 1));
        options.setMaxAliasesForCollections(MOST_ALIASES);
        options.setAllowRecursiveKeys(false);
        try {
            return new YamlText(
                    text, new Yaml(new SafeConstructor(options)).compose(new StringReader(text)));
        } catch (YAMLException | StackOverflowError e) {
            throw new IOException("no YAML", e);
        }
    }

    /**
     * The first document's node.
     *
     * @return it, or null when the text holds none
     */
    public @Nullable Node root() {
        return root;
    }

    /**
     * What stands under a path of names.
     *
     * @param node where to start
     * @param path the names
     * @return it, or null when one of them is not there
     */
    public static @Nullable Node get(@Nullable Node node, String... path) {
        Node at = node;
        for (String name : path) {
            at = child(at, name);
        }
        return at;
    }

    private static @Nullable Node child(@Nullable Node node, String key) {
        if (node instanceof MappingNode mapping) {
            for (NodeTuple tuple : mapping.getValue()) {
                if (tuple.getKeyNode() instanceof ScalarNode name && name.getValue().equals(key)) {
                    return tuple.getValueNode();
                }
            }
        }
        return null;
    }

    /**
     * The entries of a mapping.
     *
     * @param node the mapping
     * @return its values by the node of their name, in order; none when it is no mapping
     */
    public static Map<ScalarNode, Node> entries(@Nullable Node node) {
        Map<ScalarNode, Node> entries = new LinkedHashMap<>();
        if (node instanceof MappingNode mapping) {
            for (NodeTuple tuple : mapping.getValue()) {
                if (tuple.getKeyNode() instanceof ScalarNode name) {
                    entries.put(name, tuple.getValueNode());
                }
            }
        }
        return entries;
    }

    /**
     * The items of a sequence.
     *
     * @param node the sequence
     * @return them, in order; none when it is no sequence
     */
    public static List<Node> items(@Nullable Node node) {
        return node instanceof SequenceNode sequence ? sequence.getValue() : List.of();
    }

    /**
     * The text of a scalar.
     *
     * @param node the scalar
     * @return its text, or null when it is none
     */
    public static @Nullable String scalar(@Nullable Node node) {
        return node instanceof ScalarNode value ? value.getValue() : null;
    }

    /**
     * The line a node starts on.
     *
     * @param node the node
     * @return the line, counted from 1
     */
    public static int line(Node node) {
        return node.getStartMark().getLine() + 1;
    }

    /**
     * The line, from 1, of each character of a scalar's value and of its end. The value's
     * characters stand in the text in order; what lies between them is indentation, a line break
     * folded away, a quote or the rest of an escape.
     *
     * @param node a scalar of this text
     * @return a line for each character, and one more
     */
    public int[] lines(ScalarNode node) {
        String value = node.getValue();
        int[] lines = new int[value.length() + 1];
        int line = node.getStartMark().getLine();
        int at = offset(node.getStartMark());
        int end = Math.max(at, offset(node.getEndMark()));
        ScalarStyle style = node.getScalarStyle();
        if (style == ScalarStyle.LITERAL || style == ScalarStyle.FOLDED) {
            int header = text.indexOf('\n', at);
            at = header < 0 ? end : header + 1;
            line++;
        } else if (style == ScalarStyle.SINGLE_QUOTED || style == ScalarStyle.DOUBLE_QUOTED) {
            at++;
        }
        for (int v = 0; v < value.length(); v++) {
            char c = value.charAt(v);
            lines[v] = line + 1;
            while (at < end) {
                char s = text.charAt(at);
                lines[v] = line + 1;
                if (style == ScalarStyle.DOUBLE_QUOTED && s == '\\' && at + 1 < end) {
                    char escaped = text.charAt(at + 1);
                    at += escaped == 'x' ? 4 : escaped == 'u' ? 6 : escaped == 'U' ? 10 : 2;
                    if (escaped != '\n') {
                        break;
                    }
                    // An escaped line break stands for nothing in the value.
                    line++;
                    continue;
                }
                line += s == '\n' ? 1 : 0;
                at++;
                if (s == c || (Character.isWhitespace(c) && Character.isWhitespace(s))) {
                    break;
                }
            }
        }
        lines[value.length()] = line + 1;
        return lines;
    }

    private int offset(Mark mark) {
        int line = Math.min(mark.getLine(), lineStarts.length - 1);
        int start = lineStarts[line];
        int next = line + 1 < lineStarts.length ? lineStarts[line + 1] : text.length();
        int columns = Math.min(mark.getColumn(), text.codePointCount(start, next));
        return Math.min(text.offsetByCodePoints(start, columns), text.length());
    }
}
