package org.fuin.porelo.ecosystem.shared;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The signs of a window or a page that a Java program has whatever tool builds it. */
public final class JavaViews {
    /** What the person reads beside a Swing window. */
    public static final String SWING = "a program that opens a Swing window";

    private static final Set<String> SPRING_TEMPLATES =
            Set.of(
                    "org.springframework.boot:spring-boot-starter-thymeleaf",
                    "org.springframework.boot:spring-boot-starter-freemarker",
                    "org.springframework.boot:spring-boot-starter-mustache");

    private JavaViews() {}

    /**
     * Whether a library lets Spring Boot serve pages from templates.
     *
     * @param library its group and name, with a colon between
     * @return true when so
     */
    public static boolean isSpringTemplate(String library) {
        return SPRING_TEMPLATES.contains(library);
    }

    /**
     * The first page Spring Boot serves as it stands.
     *
     * @param modules the folders of the build's modules
     * @return the page's file, or empty when there is none
     */
    public static Optional<Path> springPage(List<Path> modules) {
        return modules.stream()
                .flatMap(
                        module ->
                                Stream.of("META-INF/resources", "resources", "static", "public")
                                        .map(
                                                name ->
                                                        module.resolve("src/main/resources")
                                                                .resolve(name)
                                                                .resolve("index.html")))
                .filter(Files::isRegularFile)
                .findFirst();
    }

    /**
     * The first source that opens a main window of Swing's.
     *
     * @param sources the folders of the main sources
     * @return where, or empty when there is none within the search's end
     */
    public static Optional<SourceSearch.Found> swing(List<Path> sources) {
        return new SourceSearch(
                        SourceSearch.ending(".java"),
                        folder -> false,
                        Pattern.compile("^[ \\t]*import\\s+javax\\.swing\\.", Pattern.MULTILINE),
                        Pattern.compile(
                                "\\bnew\\s+JFrame\\b|\\bextends\\s+(?:javax\\.swing\\.)?JFrame\\b"))
                .in(sources);
    }
}
