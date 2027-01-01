package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.EcosystemRefused;
import org.fuin.porelo.ecosystem.api.Extension;
import org.fuin.porelo.ecosystem.api.File;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Harm prevented: the task's build reaches other repositories than the person's own build does,
 * with the settings file the checkout holds or without it.
 */
class OwnSettingsTest extends DetectionCase {
    private static final Repository INHOUSE =
            new Repository("inhouse", "http://127.0.0.1:9420/inhouse/");

    private static final String CHECKED_IN =
            """
            <settings><profiles><profile><id>corp</id>
              <repositories><repository><id>inhouse</id>
                <url>https://repo.example.org/maven</url></repository></repositories>
            </profile></profiles>
            <activeProfiles><activeProfile>corp</activeProfile></activeProfiles></settings>
            """;

    // What a workflow puts before its steps.
    private static final String STEPS = "jobs:\n  build:\n    steps:\n";

    private List<File> configured() {
        Map<String, Object> block = new java.util.LinkedHashMap<>();
        // As the project file holds them: a dotted key below the block is a mapping.
        detect().findings().stream()
                .filter(x -> x.key().startsWith("extension."))
                .forEach(x -> put(block, x.key().substring("extension.".length()), x.value()));
        return new MavenEcosystem().configure(List.of(INHOUSE), new Extension(block));
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> block, String key, String value) {
        int dot = key.indexOf('.');
        if (dot < 0) {
            block.put(key, value);
            return;
        }
        ((Map<String, Object>)
                        block.computeIfAbsent(
                                key.substring(0, dot), k -> new java.util.LinkedHashMap<>()))
                .put(key.substring(dot + 1), value);
    }

    @Test
    void aSettingsFileTheConfigNamesInTheCheckoutIsTheBuilds() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom("settings.xml", CHECKED_IN)
                .pom(".mvn/maven.config", "-B\n-s\nsettings.xml\n");

        Finding own = only("extension.ownSettings");

        assertThat(List.of(own.value(), own.file(), own.line()))
                .as("the file, where the config names it")
                .isEqualTo(List.of("settings.xml", ".mvn/maven.config", 3));
        assertThat(own.note())
                .as("every build reads it, so no build goes without it")
                .doesNotContain("without -s");
    }

    /** Harm prevented: a mirror of every repository in the workflow's file is passed by. */
    @Test
    void aPlainBuildBesideAWorkflowsSettingsFileGoesThroughItsMirror() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        "build/settings.xml",
                        """
                        <settings><mirrors><mirror><id>inhouse</id><mirrorOf>*</mirrorOf>
                          <url>https://repo.example.org/maven</url></mirror></mirrors></settings>
                        """)
                .pom(
                        ".github/workflows/build.yml",
                        STEPS + "      - run: ./mvnw -B -s build/settings.xml verify\n");

        assertThat(configured())
                .singleElement()
                .satisfies(
                        file ->
                                assertThat(file.content())
                                        .as("the mirror takes every repository, as there")
                                        .contains("<mirrorOf>*</mirrorOf>"));
    }

    /**
     * Harm prevented: a plain build in the task, without the workflow's -s, is refused the hosts
     * the workflow's command is given.
     */
    @Test
    void aPlainBuildBesideAWorkflowsSettingsFileReachesItsRepositories() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom("build/settings.xml", CHECKED_IN)
                .pom(
                        ".github/workflows/build.yml",
                        STEPS + "      - run: ./mvnw -B -s build/settings.xml verify\n");

        assertThat(configured())
                .as("the settings a build without -s reads send it to the broker")
                .singleElement()
                .satisfies(
                        file ->
                                assertThat(file.content())
                                        .as("the repository the workflow's settings reach")
                                        .contains(INHOUSE.url()));
    }

    @Test
    void aSettingsFileAWorkflowNamesInTheCheckoutIsTheBuilds() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom("build/settings.xml", CHECKED_IN)
                .pom(
                        ".github/workflows/build.yml",
                        """
                        jobs:
                          build:
                            steps:
                              - run: ./mvnw -B -s build/settings.xml verify
                        """);

        Finding own = only("extension.ownSettings");

        assertThat(List.of(own.value(), own.file(), own.line()))
                .as("the file, where the workflow names it")
                .isEqualTo(List.of("build/settings.xml", ".github/workflows/build.yml", 4));
    }

    @Test
    void theHostsOfASettingsFileAWorkflowNamesAreTheBuilds() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom("build/settings.xml", CHECKED_IN)
                .pom(
                        ".github/workflows/build.yml",
                        STEPS + "      - run: ./mvnw -B -s build/settings.xml verify\n");

        assertThat(detect().findings())
                .as("the task reads this file, so its repositories must be reachable")
                .anyMatch(x -> x.key().equals("host.repo.example.org"));
    }

    @Test
    void aSettingsProfileTheCheckoutTurnsOnByPropertyAndFileIsTheBuilds() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        "settings.xml",
                        """
                        <settings><profiles><profile><id>standard</id>
                          <activation>
                            <property><name>filter</name><value>true</value></property>
                            <file><exists>${maven.multiModuleProjectDirectory}/.mvn/rrf/on.txt</exists></file>
                          </activation>
                          <repositories><repository><id>snapshots</id>
                            <url>https://snapshots.example.org/maven</url></repository></repositories>
                        </profile></profiles></settings>
                        """)
                .pom(".mvn/rrf/on.txt", "org.example\n")
                .pom(".mvn/maven.config", "-Dfilter=true\n-s\nsettings.xml\n");

        assertThat(detect().findings())
                .as("both conditions stand in the checkout, so Maven turns the profile on")
                .anyMatch(x -> x.key().equals("host.snapshots.example.org"))
                .noneMatch(x -> x.key().equals("unknown.profile standard"));
    }

    @Test
    void aSettingsProfileWhosePropertyTheCheckoutDoesNotSetStaysOff() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        "settings.xml",
                        """
                        <settings><profiles><profile><id>standard</id>
                          <activation>
                            <property><name>filter</name><value>true</value></property>
                          </activation>
                          <repositories><repository><id>snapshots</id>
                            <url>https://snapshots.example.org/maven</url></repository></repositories>
                        </profile></profiles></settings>
                        """)
                .pom(".mvn/maven.config", "-s\nsettings.xml\n");

        assertThat(detect().findings())
                .as("Maven leaves it off, so no host of it is opened")
                .noneMatch(x -> x.key().equals("host.snapshots.example.org"));
    }

    @Test
    void aSettingsProfileWhoseConditionTheMachineFillsInIsNamed() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        "settings.xml",
                        """
                        <settings><profiles><profile><id>stage</id>
                          <activation>
                            <property><name>stage</name><value>${env.STAGE}</value></property>
                          </activation>
                          <repositories><repository><id>staged</id>
                            <url>https://staged.example.org/maven</url></repository></repositories>
                        </profile></profiles></settings>
                        """)
                .pom(".mvn/maven.config", "-Dstage=prod\n-s\nsettings.xml\n");

        assertThat(detect().findings())
                .as("where the build runs decides it, so it is named, never left unsaid")
                .anyMatch(x -> x.key().equals("unknown.profile stage") && x.unknown());
    }

    @Test
    void settingsProfilesMergeInTheirFileOrderAsMavensDo() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        "settings.xml",
                        """
                        <settings><profiles>
                          <profile><id>a</id>
                            <activation><property><name>internal</name></property></activation>
                            <repositories><repository><id>inhouse</id>
                              <url>https://a.example.org/m2</url></repository></repositories>
                          </profile>
                          <profile><id>b</id>
                            <repositories><repository><id>inhouse</id>
                              <url>https://b.example.org/m2</url></repository></repositories>
                          </profile>
                        </profiles>
                        <activeProfiles><activeProfile>b</activeProfile></activeProfiles></settings>
                        """)
                .pom(".mvn/maven.config", "-Dinternal=true\n-s\nsettings.xml\n");

        assertThat(detect().findings())
                .as("the later profile's repository of one id is the one the build reaches")
                .anyMatch(x -> x.key().equals("host.b.example.org"))
                .noneMatch(x -> x.key().equals("host.a.example.org"));
    }

    @Test
    void aSettingsProfileOnAPropertyOfTheJvmIsNamed() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        "settings.xml",
                        """
                        <settings><profiles><profile><id>wide</id>
                          <activation>
                            <property><name>sun.arch.data.model</name><value>64</value></property>
                          </activation>
                          <repositories><repository><id>wide</id>
                            <url>https://x64.example.org/m2</url></repository></repositories>
                        </profile></profiles></settings>
                        """)
                .pom(".mvn/maven.config", "-s\nsettings.xml\n");

        assertThat(detect().findings())
                .as("the JVM the build runs on decides it, so it is named")
                .anyMatch(x -> x.key().equals("unknown.profile wide") && x.unknown());
    }

    @Test
    void aSettingsProfileTheConfigTurnsOnByIdIsTheBuilds() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        "settings.xml",
                        """
                        <settings><profiles><profile><id>corp</id>
                          <repositories><repository><id>inhouse</id>
                            <url>https://corp.example.org/maven</url></repository></repositories>
                        </profile></profiles></settings>
                        """)
                .pom(".mvn/maven.config", "-s\nsettings.xml\n-Pcorp\n");

        assertThat(detect().findings())
                .as("-P turns the settings' profile on, as Maven does")
                .anyMatch(x -> x.key().equals("host.corp.example.org"));
    }

    // A settings file whose profile corp, when on, reaches corp.example.org.
    private static String corpProfile(String activation, String active) {
        return """
                <settings><profiles><profile><id>corp</id>
                  %s
                  <repositories><repository><id>inhouse</id>
                    <url>https://corp.example.org/maven</url></repository></repositories>
                </profile></profiles>%s</settings>
                """
                .formatted(activation, active);
    }

    private static final String ON_BY_FILTER =
            "<activation><property><name>filter</name><value>true</value></property></activation>";
    private static final String ACTIVE =
            "<activeProfiles><activeProfile>corp</activeProfile></activeProfiles>";

    /**
     * Harm prevented: the build is given a host of a settings profile Maven leaves off, by a
     * property only a pom sets or by -P turning it off.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "nothing turns it on | none | -s~settings.xml",
                "-P!corp turns it off | active | -s~settings.xml~-P!corp",
                "-P on the next line turns it off | active | -s~settings.xml~-P~!corp",
                "the pom's property | filter | -s~settings.xml",
                "the parent pom's property | filter | -s~settings.xml",
                "a pom profile's property | filter | -s~settings.xml"
            })
    void aSettingsProfileMavenLeavesOffOpensNoHost(String why, String on, String config)
            throws IOException {
        String properties = "<properties><filter>true</filter></properties>";
        String pom =
                switch (why) {
                    case "the pom's property" -> project("child", properties);
                    case "the parent pom's property" ->
                            project("child", Fixture.parent("parent", "parent/pom.xml"));
                    case "a pom profile's property" ->
                            project(
                                    "child",
                                    "<profiles><profile><id>p</id><activation>"
                                            + "<activeByDefault>true</activeByDefault></activation>"
                                            + properties
                                            + "</profile></profiles>");
                    default -> project("child", "");
                };
        f.pom("pom.xml", pom)
                .pom("parent/pom.xml", project("parent", properties))
                .pom(
                        "settings.xml",
                        corpProfile(
                                on.equals("filter") ? ON_BY_FILTER : "",
                                on.equals("active") ? ACTIVE : ""))
                .pom(".mvn/maven.config", config.replace("~", "\n") + "\n");

        assertThat(detect().findings())
                .as("Maven leaves it off: %s", why)
                .noneMatch(x -> x.key().equals("host.corp.example.org"));
    }

    /** Harm prevented: a settings profile Maven turns on is left off, and its host refused. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "-D with its value on the next line | filter | -s~settings.xml~-D~filter=true",
                "-P with its id on the next line | none | -s~settings.xml~-P~corp",
                "-D joined to its value | filter | -s~settings.xml~-Dfilter=true"
            })
    void aSettingsProfileMavenTurnsOnOpensItsHost(String why, String on, String config)
            throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom("settings.xml", corpProfile(on.equals("filter") ? ON_BY_FILTER : "", ""))
                .pom(".mvn/maven.config", config.replace("~", "\n") + "\n");

        assertThat(detect().findings())
                .as("Maven turns it on: %s", why)
                .anyMatch(x -> x.key().equals("host.corp.example.org"));
    }

    /**
     * Harm prevented: of two settings profiles of one id, which Maven both turns on with a warning,
     * only one's host is opened.
     */
    @Test
    void bothSettingsProfilesOfOneIdOpenTheirHosts() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom(
                        "settings.xml",
                        """
                        <settings><profiles>
                          <profile><id>corp</id>
                            <repositories><repository><id>a</id>
                              <url>https://a.example.org/m2</url></repository></repositories>
                          </profile>
                          <profile><id>corp</id>
                            <repositories><repository><id>b</id>
                              <url>https://b.example.org/m2</url></repository></repositories>
                          </profile>
                        </profiles>
                        <activeProfiles><activeProfile>corp</activeProfile></activeProfiles></settings>
                        """)
                .pom(".mvn/maven.config", "-s\nsettings.xml\n");

        assertThat(detect().findings())
                .as("each profile's repository is reached")
                .anyMatch(x -> x.key().equals("host.a.example.org"))
                .anyMatch(x -> x.key().equals("host.b.example.org"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "outside", "missing"})
    void withoutACheckedInFileOnlyTheGeneratedOneIsRead(String which) throws IOException {
        f.pom("pom.xml", project("child", ""));
        Path outside = f.home.resolve("corp-settings.xml");
        Files.writeString(outside, CHECKED_IN);
        switch (which) {
            case "outside" -> f.pom(".mvn/maven.config", "-s\n" + outside + "\n");
            case "missing" -> f.pom(".mvn/maven.config", "-s\nnot-there.xml\n");
            default -> {}
        }

        assertThat(detect().findings()).noneMatch(x -> x.key().equals("extension.ownSettings"));
        assertThat(configured()).as("the generated file").hasSize(1);
    }

    /**
     * Harm prevented: a line the build never runs takes the generated settings away, and the task's
     * build reaches neither file's repositories.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      # old: ./mvnw -s settings.xml verify",
                "      - run: ./mvnw verify # once: mvn -s settings.xml"
            })
    void aCommentNamingASettingsFileIsNotTheBuilds(String line) throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom("settings.xml", CHECKED_IN)
                .pom(".github/workflows/build.yml", "jobs:\n  build:\n    steps:\n" + line + "\n");

        assertThat(detect().findings()).noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    @Test
    void aQuotedSettingsFileIsRead() throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom("build/settings.xml", CHECKED_IN)
                .pom(
                        ".github/workflows/build.yml",
                        STEPS + "      - run: mvn -s \"build/settings.xml\" verify\n");

        assertThat(only("extension.ownSettings").value()).isEqualTo("build/settings.xml");
    }

    /** Harm prevented: a file of the person's, linked into the checkout, is taken as its own. */
    @Test
    void aSettingsFileLinkedFromOutsideIsNotTheCheckouts() throws IOException {
        Path outside = f.home.resolve("corp-settings.xml");
        Files.writeString(outside, CHECKED_IN);
        f.pom("pom.xml", project("child", "")).pom(".mvn/maven.config", "-s\nsettings.xml\n");
        Files.createSymbolicLink(f.checkout.resolve("settings.xml"), outside);

        assertThat(detect().findings())
                .as("a link that leaves the checkout")
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    private void workflow(String name, String body) throws IOException {
        f.pom("pom.xml", project("child", ""))
                .pom("settings.xml", CHECKED_IN)
                .pom(".github/workflows/" + name, body.contains("jobs:") ? body : STEPS + body);
    }

    /**
     * Harm prevented: the build's own settings file goes unseen, and a generated one stands beside
     * it.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - run: |\n          mvn -B \\\n            -s settings.xml verify",
                "      - run: /usr/bin/mvn -s settings.xml verify",
                "      - run: $(pwd)/mvnw -s settings.xml verify",
                "      - run: sh -c \"mvn -s settings.xml verify\"",
                "      - run: MAVEN_OPTS=-Xmx1g ./mvnw --settings=settings.xml verify",
                "      - run: |\n          cd . && mvn -s 'settings.xml' verify",
                "      - run: echo \"$(date)\" && mvn -s settings.xml verify",
                "      - run: sh -c \"mvn -s \\\"settings.xml\\\" verify\"",
                "      - run: |\n          mvn -Dtag=\"build #1\" -s settings.xml verify",
                "      - run: >-\n          mvn -B\n          -s settings.xml verify",
                "      - run: |\n          cat <<EOF > notes.txt\n          ok\n          EOF\n"
                        + "          mvn -s settings.xml verify",
                "      - run: if mvn -s settings.xml verify; then echo ok; fi",
                "      - run: timeout 10m mvn -s settings.xml verify",
                "      - run: bash -ec \"mvn -s settings.xml verify\"",
                "      - run: \"mvn -s settings.xml verify\"",
                "      - run: echo \\\"; mvn -s settings.xml verify",
                "      - run: |\n          echo \"<<EOF\"\n          mvn -s settings.xml verify",
                "      - run: |\n          echo $((1<<2))\n          mvn -s settings.xml verify",
                "      - run: |\n          cat <<<x\n          mvn -s settings.xml verify",
                "      - run: mvnd -s settings.xml verify",
                "      - run: mvn -ssettings.xml verify",
                "      - run: ./mvnw -B -ssettings.xml verify"
            })
    void aSettingsFileIsFoundInTheFormsAShellReads(String run) throws IOException {
        workflow("build.yml", "jobs:\n  build:\n    steps:\n" + run + "\n");

        assertThat(only("extension.ownSettings").value())
                .as("found in %s", run)
                .isEqualTo("settings.xml");
    }

    /**
     * Harm prevented: the root's settings file is taken where the step runs Maven in a directory
     * with a file of its own, and the task's build reads the wrong repositories.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - run: cd sub && mvn -s settings.xml verify",
                "      - run: |\n          cd sub\n          mvn -s settings.xml verify",
                "      - working-directory: sub\n        run: mvn -s settings.xml verify",
                "      - run: mvn -s settings.xml verify\n        working-directory: ./sub",
                "      - run: (cd sub; mvn -s settings.xml verify)",
                "      - run: |\n          mvn -s missing.xml install; cd sub\n"
                        + "          mvn -s settings.xml verify",
                "      - run: cd sub || exit 1; mvn -s settings.xml verify",
                "      - run: pushd a; popd; pushd sub; mvn -s settings.xml verify",
                "      - working-directory: sub\n        run: cd ../sub && mvn -s settings.xml",
                "      - run: set -e; true && cd sub; mvn -s settings.xml verify",
                "      - run: |\n          (cd sub\n          mvn -s settings.xml verify\n          )",
                "      - run: |\n          (\n          cd a\n          )\n          cd sub\n"
                        + "          mvn -s settings.xml verify",
                "      - shell: pwsh\n        run: |\n          <# set up #>\n          cd sub\n"
                        + "          <# build #>\n          mvn -s settings.xml verify",
                "      - run: |\n          build() {\n          echo x\n          }\n          cd sub\n"
                        + "          mvn -s settings.xml verify",
                "      - run: |\n          if a; then if b; then x; fi; fi\n          cd sub\n"
                        + "          mvn -s settings.xml verify"
            })
    void aSettingsFileIsReadWhereTheStepRuns(String step) throws IOException {
        f.pom("sub/settings.xml", CHECKED_IN).pom("a/settings.xml", CHECKED_IN);
        workflow("build.yml", step + "\n");

        assertThat(only("extension.ownSettings").value())
                .as("where %s runs", step)
                .isEqualTo("sub/settings.xml");
    }

    /**
     * Harm prevented: the root's settings file is taken for a job that runs elsewhere, or a file
     * under a directory GitHub never joins to it.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "defaults:\n  run:\n    working-directory: sub\n" + STEPS,
                "jobs:\n  build:\n    defaults:\n      run:\n        working-directory: sub\n"
                        + "    steps:\n",
                "defaults:\n  run:\n    working-directory: a\n"
                        + "jobs:\n  build:\n    defaults:\n      run:\n        working-directory:"
                        + " sub\n    steps:\n",
                "defaults:\n  run:\n    working-directory: ${{ inputs.dir }}\n"
                        + "jobs:\n  build:\n    defaults:\n      run:\n        working-directory:"
                        + " sub\n    steps:\n",
                "jobs:\n  build:\n    defaults:\n      run:\n        working-directory: a\n"
                        + "    steps:\n      - working-directory: sub\n"
            })
    void aDefaultWorkingDirectoryIsWhereTheStepsRun(String head) throws IOException {
        f.pom("sub/settings.xml", CHECKED_IN).pom("a/sub/settings.xml", CHECKED_IN);
        String run = head.endsWith("- working-directory: sub\n") ? "        " : "      - ";
        workflow("build.yml", head + run + "run: mvn -s settings.xml verify\n");

        assertThat(only("extension.ownSettings").value())
                .as("under %s", head)
                .isEqualTo("sub/settings.xml");
    }

    /**
     * Harm prevented: a file is taken in a directory the adapter cannot know, though the build runs
     * elsewhere.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - run: cd \"$HOME\" && mvn -s settings.xml verify",
                "      - run: cd .. && mvn -s settings.xml verify",
                "      - working-directory: ${{ matrix.dir }}\n        run: mvn -s settings.xml",
                "      - run: if [ -d sub ]; then cd sub; fi; mvn -s settings.xml verify",
                "      - run: \"[ -d sub ] && cd sub; mvn -s settings.xml verify\"",
                "      - run: cd sub || true; mvn -s settings.xml verify",
                "      - run: cd -; mvn -s settings.xml verify",
                "      - run: cd; mvn -s settings.xml verify",
                "      - run: popd; mvn -s settings.xml verify"
            })
    void aSettingsFileInADirectoryNotKnownIsNotTaken(String step) throws IOException {
        f.pom("sub/settings.xml", CHECKED_IN);
        workflow("build.yml", step + "\n");

        assertThat(detect().findings())
                .as("unknown where %s runs", step)
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    /**
     * Harm prevented: a directory a command leaves only for itself moves the root's build, and the
     * file of that directory is taken.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - run: (cd sub && echo x); mvn -s settings.xml verify",
                "      - run: |\n          (cd sub; echo x)\n          mvn -s settings.xml verify",
                "      - run: V=$(cd sub && pwd) && mvn -s settings.xml verify",
                "      - run: echo `cd sub` && mvn -s settings.xml verify",
                "      - run: sh -c 'cd sub' && mvn -s settings.xml verify",
                "      - run: V=$(mvn -s settings.xml help:evaluate) && cd sub",
                "      - run: pushd sub; popd; mvn -s settings.xml verify",
                "      - run: |\n          (\n          cd sub\n          echo x\n          )\n"
                        + "          mvn -s settings.xml verify"
            })
    void aDirectoryLeftForOneCommandIsNotTheBuilds(String step) throws IOException {
        f.pom("sub/settings.xml", CHECKED_IN);
        workflow("build.yml", step + "\n");

        assertThat(only("extension.ownSettings").value())
                .as("the root's for %s", step)
                .isEqualTo("settings.xml");
    }

    /**
     * Harm prevented: a line the person points at is not the one that names the file, or the same
     * command read many times through an alias.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "- run: >~          echo start~~          mvn -s settings.xml~ | 7",
                "- run: ^echo start\\nmvn -s settings.xml^ | 4",
                "- run: echo start &&~          mvn -s settings.xml~ | 5",
                "- run: ^echo start &&~          mvn -s settings.xml^ | 5",
                "- run: %echo start &&~~          mvn -s settings.xml% | 6",
                "- run: >-~          mvn -B~          -s~          settings.xml verify~ | 7",
                "- run: ^echo \\u00e9 \\~          && mvn -s settings.xml^ | 5"
            })
    void aFileInAFoldedOrQuotedValueIsAtItsOwnLine(String step, int line) throws IOException {
        workflow(
                "build.yml",
                "      " + step.replace("~", "\n").replace("^", "\"").replace("%", "'") + "\n");

        assertThat(only("extension.ownSettings").line()).as("the line of %s", step).isEqualTo(line);
    }

    /**
     * Harm prevented: a step another shell runs is read as a POSIX shell, and its file is missed or
     * one it never passes is taken.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - shell: pwsh\n        run: mvn -s .\\build\\settings.xml verify",
                "      - shell: powershell\n        run: cd .\\build; .\\mvnw.cmd -s settings.xml",
                "      - shell: pwsh\n        run: mvn -s 'build\\settings.xml' \"-Dx=`\"a`\"\"",
                "      - shell: pwsh\n        run: '& .\\mvnw.cmd -B -s \"build\\settings.xml\"'",
                "      - shell: cmd\n        run: mvn -s build\\settings.xml verify",
                "      - shell: cmd\n        run: cd /d build && mvnw.cmd -s settings.xml verify",
                "      - shell: cmd\n        run: call mvn -s \"build\\settings.xml\" verify",
                "jobs:\n  build:\n    defaults:\n      run:\n        shell: pwsh\n    steps:\n"
                        + "      - run: mvn -s build\\settings.xml verify"
            })
    void aSettingsFileIsReadWithTheStepsShell(String step) throws IOException {
        f.pom("build/settings.xml", CHECKED_IN);
        workflow("build.yml", step + "\n");

        assertThat(only("extension.ownSettings").value())
                .as("as the shell of %s reads it", step)
                .isEqualTo("build/settings.xml");
    }

    /**
     * Harm prevented: a cd a Windows shell runs, written without a space or inside a block, is
     * taken as surely run or not run at all, and the file of the wrong directory is taken.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - shell: cmd\n        working-directory: sub\n        run: |\n"
                        + "          cd..\n          mvn -s settings.xml verify",
                "      - shell: cmd\n        working-directory: sub\n        run: |\n"
                        + "          cd\\\n          mvn -s settings.xml verify",
                "      - shell: cmd\n        working-directory: sub\n        run: |\n"
                        + "          cd/d ..\n          mvn -s settings.xml verify",
                "      - shell: pwsh\n        working-directory: sub\n        run: |\n"
                        + "          cd..\n          mvn -s settings.xml verify",
                "      - shell: pwsh\n        run: |\n          foreach ($d in $dirs) {\n"
                        + "          cd sub\n          }\n          mvn -s settings.xml verify",
                "      - shell: pwsh\n        run: |\n          function f {\n"
                        + "          cd sub\n          }\n          mvn -s settings.xml verify",
                "      - shell: pwsh\n        run: |\n          try {\n"
                        + "          cd sub\n          } catch {}\n          mvn -s settings.xml verify"
            })
    void aWindowsCdTheReadingCannotBeSureOfIsNotTheBuilds(String step) throws IOException {
        f.pom("sub/settings.xml", CHECKED_IN);
        workflow("build.yml", step + "\n");

        assertThat(detect().findings())
                .as("the file of sub is not the build's in %s", step)
                .noneMatch(
                        x ->
                                x.key().equals("extension.ownSettings")
                                        && x.value().equals("sub/settings.xml"));
    }

    /** Harm prevented: a long line of a Windows shell stops the answer for minutes or more. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {"cmd | &", "pwsh | @'x"})
    void aLongLineOfAWindowsShellIsReadQuickly(String shell, String piece) throws IOException {
        workflow(
                "build.yml",
                "      - shell: "
                        + shell
                        + "\n        run: |\n          "
                        + piece.repeat(900_000 / piece.length())
                        + "\n");

        Detection detection =
                org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                        java.time.Duration.ofSeconds(5), () -> detect(), "read in time");

        assertThat(detection.findings())
                .as("no file in a line naming none")
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    /**
     * Harm prevented: a script another language runs is read as shell, and a line it never runs
     * takes the generated settings away.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - shell: python\n        run: |\n          \"\"\"\n"
                        + "          mvn -s settings.xml verify\n          \"\"\"",
                "      - shell: node {0}\n        run: |\n          /*\n"
                        + "          mvn -s settings.xml verify\n          */",
                "      - shell: pwsh\n        run: |\n          $notes = @'\n"
                        + "          mvn -s settings.xml verify\n          '@",
                "      - shell: pwsh\n        run: |\n          <#\n"
                        + "          mvn -s settings.xml verify\n          #>"
            })
    void aScriptNoShellReadsIsNotTheBuilds(String step) throws IOException {
        workflow("build.yml", step + "\n");

        assertThat(detect().findings())
                .as("not the build's in %s", step)
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    // A job that checks the repository out into src, before the step given.
    private static final String CHECKOUT_INTO_SRC =
            STEPS + "      - uses: actions/checkout@v4\n        with:\n          path: src\n";

    /**
     * Harm prevented: a checkout into a directory of the workspace is taken for the workspace, and
     * the build's file is missed.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - working-directory: src\n        run: mvn -s settings.xml verify",
                "      - run: mvn -s src/settings.xml verify",
                "      - run: cd src && mvn -s settings.xml verify"
            })
    void aCheckoutIntoAPathMovesTheCheckoutsRoot(String step) throws IOException {
        workflow("build.yml", CHECKOUT_INTO_SRC + step + "\n");

        assertThat(only("extension.ownSettings").value())
                .as("the checkout's root for %s", step)
                .isEqualTo("settings.xml");
    }

    /**
     * Harm prevented: a file of the workspace beside a checkout moved into a directory is taken for
     * the checkout's.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - run: mvn -s settings.xml verify",
                "      - uses: actions/checkout@v4\n        with:\n          path: ${{ inputs.d }}\n"
                        + "      - run: mvn -s settings.xml verify"
            })
    void aFileOutsideAMovedCheckoutIsNotTaken(String step) throws IOException {
        workflow("build.yml", CHECKOUT_INTO_SRC + step + "\n");

        assertThat(detect().findings())
                .as("outside the checkout for %s", step)
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    /** Harm prevented: one script named by an alias is read, and named, once per alias. */
    @Test
    void aScriptReadThroughAnAliasIsReadOnce() throws IOException {
        String deep = "echo $(echo $(echo $(echo $(echo $(echo $(mvn -s settings.xml))))))";
        workflow(
                "build.yml",
                "      - run: &deep " + deep + "\n      - run: *deep\n      - run: *deep\n");

        assertThat(notesOn(".github/workflows/build.yml")).as("named once").hasSize(1);
    }

    /** Harm prevented: a workflow GitHub cannot read is passed over without a word. */
    @Test
    void aWorkflowThatIsNoYamlIsNamed() throws IOException {
        workflow("build.yml", "jobs: [\n  - run: mvn -s settings.xml\n");

        assertThat(notesOn(".github/workflows/build.yml")).as("named").hasSize(1);
    }

    /** Harm prevented: the person is sent to a line of the block that names no file. */
    @Test
    void aFileInABlockIsAtItsOwnLine() throws IOException {
        workflow(
                "build.yml",
                "      - run: |\n          echo start\n          mvn -s settings.xml\n");

        assertThat(only("extension.ownSettings").line()).as("the line of mvn").isEqualTo(6);
    }

    /** Harm prevented: a command nested too deep to read is passed over without a word. */
    @Test
    void aCommandNestedTooDeepIsNamed() throws IOException {
        workflow(
                "build.yml",
                "      - run: echo $(echo $(echo $(echo $(echo $(echo $(mvn -s settings.xml))))))\n");

        assertThat(notesOn(".github/workflows/build.yml"))
                .as("named at its line")
                .singleElement()
                .satisfies(u -> assertThat(u.line()).isEqualTo(4));
    }

    /** Harm prevented: a directory is reported as a link out of the checkout. */
    @Test
    void aDirectoryNamedLikeAWorkflowIsNoWorkflow() throws IOException {
        workflow("build.yml", "      - run: mvn verify\n");
        Files.createDirectories(f.checkout.resolve(".github/workflows/old.yml"));

        assertThat(notesOn(".github/workflows/old.yml")).as("not a workflow").isEmpty();
    }

    /** Harm prevented: the notes on what was not followed come in an order no one can follow. */
    @Test
    void theNotesComeInTheOrderOfTheFiles() throws IOException {
        Path outside = f.home.resolve("w.yml");
        Files.writeString(outside, "on: push\n");
        workflow("a.yml", "#".repeat(1024 * 1024 + 1));
        Files.createSymbolicLink(f.checkout.resolve(".github/workflows/b.yml"), outside);

        assertThat(detect().unplaced().stream().map(u -> u.file()).toList())
                .as("a before b")
                .containsSubsequence(".github/workflows/a.yml", ".github/workflows/b.yml");
    }

    /** Harm prevented: a workflow GitHub runs goes unread for the case of its name. */
    @Test
    void aWorkflowNamedInUpperCaseIsRead() throws IOException {
        workflow("BUILD.YML", "      - run: mvn -s settings.xml verify\n");

        assertThat(only("extension.ownSettings").file())
                .as("read")
                .isEqualTo(".github/workflows/BUILD.YML");
    }

    /** Harm prevented: a mention the build never runs takes the generated settings away. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - run: echo mvn -s settings.xml",
                "      - name: Build (mvn -s settings.xml)",
                "      - run: echo \"run (mvn -s settings.xml) first\"",
                "      - run: echo $(pwd)/mvnw -s settings.xml",
                "      - run: |\n          cat <<'EOF' > notes.txt\n          mvn -s settings.xml\n"
                        + "          EOF",
                "      - uses: some/action@v1\n        with:\n          script: |\n"
                        + "            mvn -s settings.xml",
                "      - run: |\n          cat <<\\EOF > notes.txt\n          mvn -s settings.xml\n"
                        + "          EOF",
                "      - run: |\n          cat <<'END-MARK' > notes.txt\n"
                        + "          mvn -s settings.xml\n          END-MARK",
                "      - run: |\n          cat <<-EOF > notes.txt\n          \tmvn -s settings.xml\n"
                        + "          \tEOF",
                "      - run: |\n          cat <<EOF > notes.txt; echo x\n          mvn -s settings.xml\n"
                        + "          EOF"
            })
    void aMentionInAnotherCommandIsNotTheBuilds(String line) throws IOException {
        workflow("build.yml", line + "\n");

        assertThat(detect().findings())
                .as("not the build's in %s", line)
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    private List<org.fuin.porelo.ecosystem.api.Unplaced> notesOn(String file) {
        return detect().unplaced().stream().filter(u -> u.file().equals(file)).toList();
    }

    /** Harm prevented: a settings file is generated and the person cannot see why. */
    @Test
    void aWorkflowTooLargeToReadIsNamed() throws IOException {
        workflow("big.yml", "      - run: mvn -s settings.xml\n" + "#".repeat(1024 * 1024));

        assertThat(notesOn(".github/workflows/big.yml")).as("named, not skipped").hasSize(1);
        assertThat(detect().findings())
                .as("its content not read")
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    /** Harm prevented: a large project's build gets a generated settings file it never uses. */
    @Test
    void everyWorkflowIsReadHoweverMany() throws IOException {
        f.pom("pom.xml", project("child", ""));
        for (int i = 0; i < 200; i++) {
            f.pom(".github/workflows/w%03d.yml".formatted(i), "on: push\n");
        }
        f.pom("settings.xml", CHECKED_IN)
                .pom(".github/workflows/w200.yml", STEPS + "      - run: mvn -s settings.xml\n");

        assertThat(notesOn(".github/workflows/w200.yml")).as("not passed over").isEmpty();
        assertThat(only("extension.ownSettings").file())
                .as("the 201st read")
                .isEqualTo(".github/workflows/w200.yml");
    }

    /** Harm prevented: a file outside the checkout is read as the checkout's workflow. */
    @Test
    void aWorkflowLinkedFromOutsideIsNamedAndNotRead() throws IOException {
        Path outside = f.home.resolve("w.yml");
        Files.writeString(outside, "      - run: mvn -s settings.xml\n");
        f.pom("pom.xml", project("child", "")).pom("settings.xml", CHECKED_IN);
        Files.createDirectories(f.checkout.resolve(".github/workflows"));
        Files.createSymbolicLink(f.checkout.resolve(".github/workflows/w.yml"), outside);

        assertThat(detect().findings())
                .as("not read")
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
        assertThat(notesOn(".github/workflows/w.yml")).as("named").hasSize(1);
    }

    /** Harm prevented: which of two files counts is decided by the order of files, unseen. */
    @Test
    void aSecondSettingsFileIsNamed() throws IOException {
        workflow("a.yml", "      - run: mvn -s settings.xml\n");
        f.pom("other.xml", CHECKED_IN)
                .pom(
                        ".github/workflows/b.yml",
                        STEPS
                                + "      - run: mvn -s other.xml\n"
                                + "      - run: mvn -s other.xml\n");

        assertThat(only("extension.ownSettings").value())
                .as("the first taken")
                .isEqualTo("settings.xml");
        assertThat(notesOn(".github/workflows/b.yml"))
                .as("the other named once")
                .singleElement()
                .satisfies(u -> assertThat(u.note()).contains("other.xml"));
    }

    /**
     * Harm prevented: a step on a Windows runner with no shell set is read as bash, which GitHub
     * runs there in pwsh, and the file of its own cd is missed.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "jobs:\n  build:\n    runs-on: windows-latest\n    steps:\n"
                        + "      - run: cd .\\build; mvn -s settings.xml verify",
                "jobs:\n  build:\n    runs-on: [windows-2022]\n    steps:\n"
                        + "      - run: mvn -s build\\settings.xml verify",
                "jobs:\n  build:\n    runs-on: [self-hosted, windows]\n    steps:\n"
                        + "      - run: mvn -s build\\settings.xml verify",
                "jobs:\n  build:\n    runs-on:\n      group: w\n      labels: windows-latest\n"
                        + "    steps:\n      - run: mvn -s build\\settings.xml verify",
                "jobs:\n  build:\n    runs-on: windows-latest\n    steps:\n"
                        + "      - shell: pwsh\n        run: |\n          if ($x) { echo y }\n"
                        + "          cd build\n          mvn -s settings.xml verify"
            })
    void aStepOnAWindowsRunnerIsReadAsPwsh(String body) throws IOException {
        f.pom("build/settings.xml", CHECKED_IN);
        workflow("build.yml", body + "\n");

        assertThat(only("extension.ownSettings").value())
                .as("as pwsh reads %s", body)
                .isEqualTo("build/settings.xml");
    }

    /**
     * Harm prevented: a step bash runs, on Linux or by its own shell on Windows, is read as pwsh,
     * and a bash escape is misread.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "    runs-on: ubuntu-latest\n    steps:\n      - run: |\n",
                "    runs-on: windows-latest\n    steps:\n      - shell: bash\n        run: |\n"
            })
    void aStepBashRunsIsReadAsBash(String job) throws IOException {
        workflow(
                "build.yml",
                "jobs:\n  build:\n"
                        + job
                        + "          mvn -B \\\n            -s settings.xml verify\n");

        assertThat(only("extension.ownSettings").value()).isEqualTo("settings.xml");
    }

    /**
     * Harm prevented: a runner chosen by an expression or a group is read as bash, and a file a
     * Windows leg never passes is taken.
     */
    @ParameterizedTest
    @ValueSource(strings = {"${{ matrix.os }}", "[self-hosted, '${{ inputs.os }}']", "{group: w}"})
    void aStepOnARunnerNotWrittenOutIsNotRead(String runsOn) throws IOException {
        // bash reads build\settings.xml as buildsettings.xml, pwsh as build/settings.xml.
        f.pom("buildsettings.xml", CHECKED_IN);
        workflow(
                "build.yml",
                "jobs:\n  build:\n    runs-on: "
                        + runsOn
                        + "\n    steps:\n      - run: mvn -s build\\settings.xml verify\n");

        assertThat(detect().findings())
                .as("which shell runs it is not known under %s", runsOn)
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    /**
     * Harm prevented: a second checkout of the own repository at another ref is read as the first,
     * and the file a build of that other ref names is taken for the checkout's.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - uses: actions/checkout@v4\n"
                        + "      - uses: actions/checkout@v4\n        with:\n          ref: gh-pages\n"
                        + "          path: pages\n"
                        + "      - working-directory: pages\n        run: mvn -s settings.xml",
                "      - uses: actions/checkout@v4\n"
                        + "      - uses: actions/checkout@v4\n        with:\n          ref: release\n"
                        + "      - run: mvn -s settings.xml verify"
            })
    void aCheckoutOfAnotherRefIsNotTheCheckouts(String step) throws IOException {
        workflow("build.yml", step + "\n");

        assertThat(detect().findings())
                .as("another ref's file for %s", step)
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    /** Harm prevented: the one checkout of a job, at the ref it names, is read as another's. */
    @Test
    void aCheckoutOfTheRunsOwnRefIsTheCheckouts() throws IOException {
        workflow(
                "build.yml",
                "      - uses: actions/checkout@v4\n        with:\n"
                        + "          ref: ${{ github.event.pull_request.head.sha }}\n"
                        + "      - run: mvn -s settings.xml verify\n");

        assertThat(only("extension.ownSettings").value()).isEqualTo("settings.xml");
    }

    /**
     * Harm prevented: a cd inside a function body, or under a condition nested on one line, is
     * taken as surely run, and the file of a directory the build may never enter is taken.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "      - run: |\n          build() {\n          cd sub\n          }\n"
                        + "          mvn -s settings.xml verify",
                "      - run: |\n          function build {\n          echo x\n          cd sub\n"
                        + "          }\n          mvn -s settings.xml verify",
                "      - run: |\n          build()\n          {\n          cd sub\n          }\n"
                        + "          mvn -s settings.xml verify",
                "      - run: if a; then if b; then x; fi; cd sub; fi; mvn -s settings.xml",
                "      - run: |\n          if a; then if b; then x; fi\n          cd sub\n"
                        + "          fi\n          mvn -s settings.xml verify",
                "      - run: while a; do if b; then x; fi; cd sub; done; mvn -s settings.xml",
                "      - run: if a; then for d in x; do y; done; cd sub; fi; mvn -s settings.xml",
                "      - run: if a; then command -v done; cd sub; fi; mvn -s settings.xml"
            })
    void aPosixCdTheReadingCannotBeSureOfIsNotTheBuilds(String step) throws IOException {
        f.pom("sub/settings.xml", CHECKED_IN);
        workflow("build.yml", step + "\n");

        assertThat(detect().findings())
                .as("the file of sub is not the build's in %s", step)
                .noneMatch(
                        x ->
                                x.key().equals("extension.ownSettings")
                                        && x.value().equals("sub/settings.xml"));
    }

    private static final String RUN = "      - run: |\n          ";

    /** Harm prevented: a quoted brace opens a group, and the build's file is lost unsaid. */
    @Test
    void aQuotedBraceIsNoGroup() throws IOException {
        f.pom("a/ci/s.xml", CHECKED_IN);
        workflow("build.yml", RUN + "\"{\" x\n          cd a\n          mvn -s ci/s.xml verify\n");

        assertThat(only("extension.ownSettings").value())
                .as("cd a runs in the shell itself")
                .isEqualTo("a/ci/s.xml");
    }

    /**
     * Harm prevented: a quoted brace, or one in a text of several lines, closes a function's body,
     * and the file of a directory the build never enters is taken.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "f() {\n          '}'\n          cd a\n          }\n",
                "f() {\n          echo \"\n          }\n          \"\n          cd a\n          }\n",
                "if x; then\n          echo '\n          fi\n          '\n          cd a\n          fi\n"
            })
    void aBraceInAQuotedTextOfSeveralLinesClosesNothing(String script) throws IOException {
        f.pom("a/ci/s.xml", CHECKED_IN);
        workflow("build.yml", RUN + script + "          mvn -s ci/s.xml verify\n");

        assertThat(detect().findings())
                .as("a cd that may never run in %s", script)
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
    }

    /**
     * Harm prevented: what a quoted text of several lines runs or holds is misread or misplaced.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '^',
            value = {
                "echo \"~mvn -s other.xml~\"~mvn -s settings.xml | 8",
                "V=\"$(~cd sub~mvn -s ../settings.xml help:evaluate~)\" | 7",
                "bash -c '~set -e~mvn -s settings.xml verify~' | 7",
                "gh pr create --body \"$(cat <<'EOF'~it's done~EOF~)\"~mvn -s settings.xml | 9",
                "echo \"$(x # don't~)\"~mvn -s settings.xml | 7",
                "case_x() { echo x; }~V=$(case_x)~mvn -s settings.xml | 7",
                "echo $'it\\'s'~mvn -s settings.xml | 6",
                "V=\"$(case $x in~a) echo \"y\";;~esac)\"~mvn -s settings.xml | 8",
                "echo \"${A:-it's}\" ${B:-;} \"$(echo ${C#*)})\"~mvn -s settings.xml | 6",
                "((x = 1 << 2))~mvn -s settings.xml | 6"
            })
    void aTextOfSeveralLinesIsReadAsOne(String script, int line) throws IOException {
        f.pom("other.xml", CHECKED_IN);
        workflow("build.yml", RUN + script.replace("~", "\n          ") + "\n");

        Finding own = only("extension.ownSettings");

        assertThat(List.of(own.value(), own.line()))
                .as("the file and its line in %s", script)
                .isEqualTo(List.of("settings.xml", line));
    }

    /** Harm prevented: of two files a given text passes, the second is dropped without a word. */
    @Test
    void aSecondSettingsFileInATextGivenToAShellIsNamed() throws IOException {
        f.pom("other.xml", CHECKED_IN);
        workflow(
                "build.yml",
                RUN
                        + "bash -c '\n          mvn -s settings.xml verify\n"
                        + "          mvn -s other.xml deploy\n          '\n");

        assertThat(only("extension.ownSettings").value()).as("the first").isEqualTo("settings.xml");
        assertThat(notesOn(".github/workflows/build.yml"))
                .as("the second, at its line")
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.note()).contains("other.xml");
                            assertThat(u.line()).isEqualTo(7);
                        });
    }

    /** Harm prevented: a step whose quotes are not understood is passed over without a word. */
    @Test
    void aQuoteNeverClosedIsNamedOnlyWhereMavenMayReadAFile() throws IOException {
        workflow("a.yml", RUN + "echo it's\n          mvn -s settings.xml\n");
        f.pom(".github/workflows/b.yml", STEPS + RUN + "echo it's\n          mvn verify\n");

        assertThat(notesOn(".github/workflows/a.yml"))
                .as("named where the quote opens")
                .singleElement()
                .satisfies(u -> assertThat(u.line()).isEqualTo(5));
        assertThat(notesOn(".github/workflows/b.yml")).as("no settings file").isEmpty();
    }

    /** Harm prevented: a Windows runner with a label of its own is read as bash. */
    @Test
    void aRunnerWhoseSystemIsNotNamedIsNotReadAsBash() throws IOException {
        f.pom("a/ci/s.xml", CHECKED_IN).pom("ci/s.xml", CHECKED_IN);
        workflow(
                "build.yml",
                onRunner("[self-hosted, win-2022]")
                        + RUN
                        + "Set-Location a\n          mvn -s ci/s.xml verify\n");

        assertThat(detect().findings())
                .as("never the file bash would read")
                .noneMatch(x -> x.key().equals("extension.ownSettings"));
        assertThat(notesOn(".github/workflows/build.yml"))
                .as("named as not read, where its script starts")
                .singleElement()
                .satisfies(u -> assertThat(u.line()).isEqualTo(6));
    }

    /** Harm prevented: the file of every runner with a label of its own is lost. */
    @ParameterizedTest
    @ValueSource(strings = {"big", "[self-hosted, big]", "self-hosted"})
    void aScriptBothShellsReadAlikeKeepsItsFile(String runner) throws IOException {
        workflow("build.yml", onRunner(runner) + "      - run: mvn -B -s settings.xml verify\n");

        assertThat(only("extension.ownSettings").value())
                .as("the same in both shells on %s", runner)
                .isEqualTo("settings.xml");
        assertThat(notesOn(".github/workflows/build.yml")).as("nothing left unread").isEmpty();
    }

    private static String onRunner(String runner) {
        return "jobs:\n  build:\n    runs-on: " + runner + "\n    steps:\n";
    }

    /** Harm prevented: a block Porelo passes unread points the adapter out of the checkout. */
    @ParameterizedTest
    @ValueSource(strings = {"../settings.xml", "/etc/maven/settings.xml", "a/../../b.xml", ""})
    void anOwnSettingsOutsideTheCheckoutIsRefusedNamingItsKey(String path) {
        assertThatThrownBy(
                        () ->
                                new MavenEcosystem()
                                        .configure(
                                                List.of(INHOUSE),
                                                new Extension(Map.of("ownSettings", path))))
                .isInstanceOfSatisfying(
                        EcosystemRefused.class,
                        e ->
                                assertThat(e.detail())
                                        .as("names the key")
                                        .contains("extensions.maven.ownSettings"));
    }
}
