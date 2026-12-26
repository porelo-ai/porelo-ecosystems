package org.fuin.porelo.ecosystem.shared;

import java.util.List;
import java.util.stream.Stream;

/**
 * A tool whose vendor packs it for each processor: the archive for each, or why there is none. The
 * image line takes the one of the machine the image is built on, so one file serves both.
 *
 * @param x64 the one for x86-64
 * @param arm64 the one for arm64
 */
public record ToolArchives(Archive x64, Archive arm64) implements ToolSource {
    /** What a processor gets. */
    public sealed interface Archive permits Found, Missing {}

    /**
     * An archive.
     *
     * @param tool it
     */
    public record Found(ToolDownload tool) implements Archive {}

    /**
     * No archive.
     *
     * @param why the reason, which the image build ends with there
     */
    public record Missing(String why) implements Archive {
        /** Keeps of the reason what can stand between quotes in a line that runs as root. */
        public Missing {
            why = why.replaceAll("[^A-Za-z0-9 .,:;()+_/-]", "?");
        }
    }

    /** Takes the two when at least one is an archive. */
    public ToolArchives {
        if (x64 instanceof Missing && arm64 instanceof Missing) {
            throw new IllegalArgumentException("no archive for any processor");
        }
    }

    /**
     * What one processor gets.
     *
     * @param processor the processor
     * @return its archive, or why there is none
     */
    public Archive of(Processor processor) {
        return switch (processor) {
            case X86_64 -> x64;
            case ARM64 -> arm64;
        };
    }

    @Override
    public List<ToolDownload> downloads() {
        return Stream.of(x64, arm64)
                .flatMap(
                        one ->
                                one instanceof Found(ToolDownload tool)
                                        ? Stream.of(tool)
                                        : Stream.empty())
                .toList();
    }

    /**
     * The version of the first archive, x86-64's where there is one.
     *
     * @return the version
     */
    public String version() {
        return downloads().getFirst().version();
    }

    /**
     * Whether the processors get different things, which the person reads before confirming.
     *
     * @return true when one has no archive, or another version
     */
    public boolean uneven() {
        return downloads().stream().map(ToolDownload::version).distinct().count() > 1
                || downloads().size() < Processor.values().length;
    }

    /**
     * What is installed, in words for a note.
     *
     * @param tool the tool, with {@code %s} where its version is to stand, such as {@code Temurin
     *     %s for Java 21}
     * @return the words, naming each processor's version where they differ and the one without an
     *     archive
     */
    public String said(String tool) {
        List<String> versions = downloads().stream().map(ToolDownload::version).distinct().toList();
        String version =
                versions.size() == 1
                        ? versions.getFirst()
                        : versions.getFirst()
                                + " on "
                                + Processor.X86_64.shown()
                                + " and "
                                + versions.getLast()
                                + " on "
                                + Processor.ARM64.shown();
        StringBuilder words = new StringBuilder(tool.replace("%s", version));
        for (Processor processor : Processor.values()) {
            if (of(processor) instanceof Missing(String why)) {
                words.append("; on ")
                        .append(processor.shown())
                        .append(" the image build ends: ")
                        .append(why);
            }
        }
        return words.toString();
    }
}
