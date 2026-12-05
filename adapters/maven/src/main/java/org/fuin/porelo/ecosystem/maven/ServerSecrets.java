package org.fuin.porelo.ecosystem.maven;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.jspecify.annotations.Nullable;

/**
 * Reads what the servers of one settings file send, values included. The offer of credentials is
 * its only reader; no other answer of the adapter holds what it reads.
 */
final class ServerSecrets {
    private static final int MAX_SETTINGS_BYTES = 4 * 1024 * 1024;
    private static final String SERVERS = "settings/servers";
    private static final String SERVER = SERVERS + "/server";
    private static final String PROPERTIES = SERVER + "/configuration/httpHeaders";
    private static final String PROPERTY = PROPERTIES + "/property";
    private static final Pattern FROM_ENVIRONMENT =
            Pattern.compile("\\$\\{env\\.[A-Za-z_][A-Za-z0-9_]*}");

    private ServerSecrets() {}

    /** How Maven reads a value: as it stands, or by filling in or decrypting it first. */
    enum Form {
        /** As it stands. */
        PLAIN,
        /** From an environment variable of the build. */
        ENVIRONMENT,
        /** From an expression Maven fills in. */
        EXPRESSION,
        /** Encrypted with Maven's master password. */
        ENCRYPTED;

        /**
         * Reads the form of a value as it is written.
         *
         * @param written the value
         * @return its form
         */
        static Form of(String written) {
            if (FROM_ENVIRONMENT.matcher(written).matches()) {
                return Form.ENVIRONMENT;
            }
            if (written.contains("${")) {
                return Form.EXPRESSION;
            }
            // Maven decrypts whatever stands between braces, in both its versions' forms.
            int open = written.indexOf('{');
            if (open >= 0 && written.indexOf('}', open) > open) {
                return Form.ENCRYPTED;
            }
            return Form.PLAIN;
        }
    }

    /**
     * A header a server sends.
     *
     * @param name its name, empty when none is written
     * @param value its value as written, a secret
     */
    record Header(String name, String value) {
        @Override
        public String toString() {
            return "Header[name=" + name + "]";
        }
    }

    /**
     * What one server sends.
     *
     * @param line the line of its id
     * @param username its username as written, null when none
     * @param password its password as written, a secret, null when none
     * @param privateKey whether it names a private key
     * @param headers the headers it sends
     */
    record Server(
            int line,
            @Nullable String username,
            @Nullable String password,
            boolean privateKey,
            List<Header> headers) {
        @Override
        public String toString() {
            return "Server[line=" + line + ", headers=" + headers + "]";
        }
    }

    /**
     * Reads the servers of a settings file, the last of an id winning as Maven adds them in turn.
     *
     * @param file the settings file
     * @param fillIn fills in an id as Maven does, so that it names the server the hosts name
     * @return each server by its id; none when the file is missing or does not parse, as then Maven
     *     sends nothing from it either
     * @throws IOException when the file cannot be read or is too large
     */
    static Map<String, Server> read(Path file, UnaryOperator<String> fillIn) throws IOException {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(file)) {
            bytes = in.readNBytes(MAX_SETTINGS_BYTES + 1);
        } catch (NoSuchFileException e) {
            return Map.of();
        }
        if (bytes.length > MAX_SETTINGS_BYTES) {
            throw new IOException("larger than " + MAX_SETTINGS_BYTES + " bytes: " + file);
        }
        try {
            return parse(bytes, fillIn);
        } catch (XMLStreamException e) {
            // The parser's message can quote the file, and the file holds secrets.
            return Map.of();
        }
    }

    private static Map<String, Server> parse(byte[] bytes, UnaryOperator<String> fillIn)
            throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        Map<String, Server> servers = new LinkedHashMap<>();
        Deque<String> path = new ArrayDeque<>();
        ServerDraft server = null;
        String headerName = null;
        String headerValue = null;
        XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(bytes));
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.DTD) {
                return Map.of();
            }
            if (event == XMLStreamConstants.START_ELEMENT) {
                String name = reader.getLocalName();
                String parent = String.join("/", path.reversed());
                if (parent.equals(SERVERS) && name.equals("server")) {
                    server = new ServerDraft();
                } else if (parent.equals(PROPERTIES) && name.equals("property")) {
                    headerName = "";
                    headerValue = null;
                } else if (server != null && parent.equals(SERVER)) {
                    int line = reader.getLocation().getLineNumber();
                    switch (name) {
                        case "id" -> {
                            server.id = fillIn.apply(reader.getElementText().strip());
                            server.line = line;
                            continue;
                        }
                        case "username" -> {
                            server.username = reader.getElementText().strip();
                            continue;
                        }
                        case "password" -> {
                            server.password = reader.getElementText().strip();
                            continue;
                        }
                        case "privateKey" -> {
                            reader.getElementText();
                            server.privateKey = true;
                            continue;
                        }
                        default -> {}
                    }
                } else if (server != null && parent.equals(PROPERTY)) {
                    switch (name) {
                        case "name" -> {
                            headerName = reader.getElementText().strip();
                            continue;
                        }
                        case "value" -> {
                            headerValue = reader.getElementText().strip();
                            continue;
                        }
                        default -> {}
                    }
                }
                path.push(name);
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                path.pop();
                String parent = String.join("/", path.reversed());
                String name = reader.getLocalName();
                if (parent.equals(SERVERS) && name.equals("server") && server != null) {
                    if (server.id != null) {
                        servers.put(
                                server.id,
                                new Server(
                                        server.line,
                                        server.username,
                                        server.password,
                                        server.privateKey,
                                        List.copyOf(server.headers)));
                    }
                    server = null;
                } else if (parent.equals(PROPERTIES) && name.equals("property")) {
                    if (server != null && headerValue != null) {
                        server.headers.add(
                                new Header(headerName == null ? "" : headerName, headerValue));
                    }
                    headerName = null;
                    headerValue = null;
                }
            }
        }
        return servers;
    }

    private static final class ServerDraft {
        @Nullable String id;
        int line;
        @Nullable String username;
        @Nullable String password;
        boolean privateKey;
        final List<Header> headers = new ArrayList<>();
    }
}
