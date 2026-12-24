package org.fuin.porelo.ecosystem.shared;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Reads a file a checkout or a person holds, never more of it than a bound. */
public final class BoundedFile {
    /** Enough for any file written by hand. */
    public static final int BY_HAND = 1024 * 1024;

    /** Lock files of large repositories reach some ten megabytes. */
    public static final int LOCK = 64 * 1024 * 1024;

    private BoundedFile() {}

    /**
     * A file's bytes.
     *
     * @param file the file
     * @param most the most it may hold
     * @return them, or empty when it is no regular file, holds more or cannot be read
     */
    public static Optional<byte[]> bytes(Path file, int most) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(most + 1);
            return bytes.length > most ? Optional.empty() : Optional.of(bytes);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * A file's text in UTF-8, without a byte order mark.
     *
     * @param file the file
     * @param most the most bytes it may hold
     * @return it, or empty when it is no regular file, holds more or cannot be read
     */
    public static Optional<String> text(Path file, int most) {
        return bytes(file, most)
                .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                .map(text -> text.startsWith("\uFEFF") ? text.substring(1) : text);
    }

    /**
     * Whether a file is there and yet not read, which an answer says instead of passing it by.
     *
     * @param file the file
     * @param most the most bytes it may hold
     * @return true when so
     */
    public static boolean unreadable(Path file, int most) {
        return Files.isRegularFile(file) && bytes(file, most).isEmpty();
    }
}
