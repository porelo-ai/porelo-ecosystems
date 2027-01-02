package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: the build fails in its box on a program the image lacks. */
class SystemPackagesTest extends DetectionCase {
    @Test
    void aPluginThatRunsAProgramNamesItsPackage() throws IOException {
        f.pom(
                "pom.xml",
                project("child", plugin("org.graalvm.buildtools", "native-maven-plugin", "")));

        assertThat(only("package.gcc").value()).isEqualTo("gcc");
        assertThat(only("package.libc6-dev").value())
                .as("native-image links against it")
                .isEqualTo("libc6-dev");
        assertThat(only("graalvm.version").line())
                .as("Resolve fetches GraalVM for this, naming the plugin")
                .isPositive();
        assertThat(only("package.zlib1g-dev").line()).as("the plugin's line").isPositive();
    }

    @Test
    void aNativeBuildInTwoModulesStandsWhereItsPackagesDo() throws IOException {
        String plugin = plugin("org.graalvm.buildtools", "native-maven-plugin", "");
        f.pom("pom.xml", project("root", "<modules><module>a</module><module>b</module></modules>"))
                .pom("a/pom.xml", project("a", plugin))
                .pom("b/pom.xml", project("b", plugin));

        assertThat(only("graalvm.version").file())
                .as("one tool, one place, as its packages")
                .isEqualTo(only("package.gcc").file());
    }

    @Test
    void aPluginOnlyManagedNeedsNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        """
                          <build><pluginManagement><plugins><plugin>
                            <groupId>org.graalvm.buildtools</groupId>
                            <artifactId>native-maven-plugin</artifactId>
                          </plugin></plugins></pluginManagement></build>
                        """));

        assertThat(detect().findings())
                .as("no build runs it")
                .noneMatch(x -> x.key().equals("package.gcc"));
    }

    @Test
    void whatExecRunsIsNamedAndOwnScriptsAreNot() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.codehaus.mojo",
                                "exec-maven-plugin",
                                """
                                <executions>
                                  <execution><id>a</id><configuration><executable>/usr/bin/protoc</executable></configuration></execution>
                                  <execution><id>b</id><configuration><executable>./gen.sh</executable></configuration></execution>
                                  <execution><id>d</id><configuration><executable>${java.home}/bin/java</executable></configuration></execution>
                                  <execution><id>c</id><configuration><executable>${tool.path}</executable></configuration></execution>
                                </executions>
                                """)));

        List<Finding> packages =
                detect().findings().stream().filter(x -> x.key().startsWith("package.")).toList();

        assertThat(packages)
                .extracting(Finding::key)
                .as(
                        "protoc under the package that holds it; neither its own script nor the JDK's java needs a package")
                .containsExactlyInAnyOrder(
                        "package.protobuf-compiler",
                        "package.${tool.path}",
                        "package.default-jdk-headless",
                        "package.maven");
        assertThat(only("package.${tool.path}").unknown()).as("never guessed").isTrue();
    }

    @Test
    void theCodehausRpmPluginNeedsRpmbuildFromTheRpmPackage() throws IOException {
        f.pom("pom.xml", project("child", plugin("org.codehaus.mojo", "rpm-maven-plugin", "")));

        assertThat(only("package.rpm").value())
                .as("rpm-maven-plugin runs rpmbuild, which Ubuntu's rpm package holds")
                .isEqualTo("rpm");
        assertThat(only("package.rpm").line())
                .as("the plugin's line, so the person reads why")
                .isPositive();
    }

    @Test
    void aScriptOfTheCheckoutNamedByItsFullPathNeedsNoPackage() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.codehaus.mojo",
                                "exec-maven-plugin",
                                "<configuration><executable>${project.basedir}/tools/gen.sh"
                                        + "</executable></configuration>")));

        assertThat(detect().findings())
                .as("no distribution packages the checkout's own script")
                .noneMatch(x -> x.key().equals("package.gen.sh"));
    }

    /**
     * Harm prevented: the image tries to install a package named after a program, which no
     * distribution holds, and the task never builds.
     */
    @Test
    void aProgramNoPackageIsKnownToHoldIsNamedUnplacedAtItsLine() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.codehaus.mojo",
                                "exec-maven-plugin",
                                """
                                <executions>
                                  <execution><id>a</id><configuration><executable>flutter</executable></configuration></execution>
                                  <execution><id>b</id><configuration><executable>/opt/dart/bin/dart</executable></configuration></execution>
                                  <execution><id>g</id><configuration><executable>git</executable></configuration></execution>
                                </executions>
                                """)));

        Detection detection = detect();

        assertThat(detection.findings())
                .as("no package is guessed from a program's name")
                .noneMatch(
                        x -> x.key().equals("package.flutter") || x.key().equals("package.dart"));
        assertThat(detection.findings())
                .as("a program known by its bare name stays its package")
                .anyMatch(x -> x.key().equals("package.git"));
        assertThat(detection.unplaced())
                .as("each program named at its executable's line, in the order read")
                .filteredOn(u -> u.note().startsWith("exec-maven-plugin runs "))
                .extracting(u -> u.note().split(",")[0], u -> u.file(), u -> u.line() > 0)
                .containsExactly(
                        tuple("exec-maven-plugin runs flutter", "pom.xml", true),
                        tuple("exec-maven-plugin runs dart", "pom.xml", true));
    }

    /** Harm prevented: the draft asks the person for a program the image has. */
    @Test
    void aProgramEveryImageHasIsNotNamed() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "org.codehaus.mojo",
                                "exec-maven-plugin",
                                """
                                <executions>
                                  <execution><id>a</id><configuration><executable>cp</executable></configuration></execution>
                                  <execution><id>b</id><configuration><executable>/bin/mkdir</executable></configuration></execution>
                                  <execution><id>c</id><configuration><executable>flutter</executable></configuration></execution>
                                  <execution><id>d</id><configuration><executable>/opt/x/mv</executable></configuration></execution>
                                </executions>
                                """)));

        assertThat(notesOn("exec-maven-plugin"))
                .as("only what the image may lack, a path of its own among it")
                .containsExactly("exec-maven-plugin runs flutter", "exec-maven-plugin runs mv");
    }

    /** Harm prevented: a profile left off sends the person after a program the image has. */
    @Test
    void aProfileLeftOffNamesOnlyWhatMayNeedMore() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<profiles>"
                                + profileOff("copies", exec("cp", "a", "b"))
                                + profileOff("script", exec("bash", "gen.sh"))
                                + profileOff("perl", exec("perl", "gen.pl"))
                                + profileOff("awk", exec("awk", "-f", "gen.awk"))
                                + profileOff("app", exec("flutter"))
                                + "</profiles>"));

        assertThat(detect().unplaced())
                .as("a shell's or an interpreter's script may need more than the image has")
                .filteredOn(u -> u.note().contains("; exec-maven-plugin in it runs "))
                .extracting(u -> u.note().replaceAll(".* in it runs ([^,]*),.*", "$1"))
                .containsExactly("bash", "perl", "awk", "flutter");
    }

    private static String profileOff(String id, String build) {
        return "<profile><id>" + id + "</id>" + build + "</profile>";
    }

    private List<String> notesOn(String plugin) {
        return detect().unplaced().stream()
                .filter(u -> u.note().startsWith(plugin + " runs "))
                .map(u -> u.note().split(",")[0])
                .toList();
    }

    private static String exec(String executable, String... arguments) {
        StringBuilder all = new StringBuilder();
        for (String argument : arguments) {
            all.append("<argument>").append(argument).append("</argument>");
        }
        return plugin(
                "org.codehaus.mojo",
                "exec-maven-plugin",
                "<configuration><executable>"
                        + executable
                        + "</executable><arguments>"
                        + all
                        + "</arguments></configuration>");
    }

    private static String antrun(String target) {
        return plugin(
                "org.apache.maven.plugins",
                "maven-antrun-plugin",
                "<executions><execution><id>gen</id><configuration><target>"
                        + target
                        + "</target></configuration></execution></executions>");
    }

    private void scriptRun(String build, String script) throws IOException {
        f.pom("pom.xml", project("child", build)).pom("gen.sh", script);
    }

    private List<Unplaced> notesOnScripts() {
        return detect().unplaced().stream().filter(u -> u.note().contains(" runs gen.")).toList();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "./gen.sh",
                "${project.basedir}/gen.sh",
                "gen.sh",
                "bash gen.sh",
                "sh -e ./gen.sh",
                "sh -c ./gen.sh",
                "bash -euo pipefail gen.sh",
                "bash ${project.basedir}/gen.sh"
            })
    void aScriptTheBuildRunsNamesThePackageOfItsProgram(String command) throws IOException {
        String[] words = command.split(" ");
        scriptRun(
                exec(words[0], Arrays.copyOfRange(words, 1, words.length)),
                "#!/bin/sh\nset -e\nprotoc --java_out=x a.proto\n");

        Finding found = only("package.protobuf-compiler");

        assertThat(found.note()).as("the script and its line").contains("gen.sh:3");
        assertThat(List.of(found.file(), found.line() > 0))
                .as("where the pom runs the script")
                .isEqualTo(List.of("pom.xml", true));
        assertThat(notesOnScripts()).as("nothing is left out for %s", command).isEmpty();
        assertThat(detect().unplaced())
                .as("the image has the shell")
                .noneMatch(u -> u.note().contains("no package known here holds"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<exec executable='./gen.sh'/>",
                "<sequential><exec executable='${basedir}/gen.sh' failonerror='true'/></sequential>",
                "<exec executable='bash'><arg value='gen.sh'/></exec>",
                "<exec executable='sh' dir='${project.basedir}'><arg line='-e gen.sh a'/></exec>"
            })
    void aScriptAntrunRunsNamesThePackageOfItsProgram(String target) throws IOException {
        scriptRun(antrun(target), "#!/bin/bash\nprotoc a.proto\n");

        Finding found = only("package.protobuf-compiler");

        assertThat(List.of(found.file(), found.line() > 0))
                .as("where the pom runs the script")
                .isEqualTo(List.of("pom.xml", true));
    }

    /** Harm prevented: a shell the plugin names for all its executions hides their scripts. */
    @Test
    void anExecutionsArgumentsJoinThePluginsExecutable() throws IOException {
        scriptRun(
                plugin(
                        "org.codehaus.mojo",
                        "exec-maven-plugin",
                        "<configuration><executable>bash</executable></configuration><executions>"
                                + "<execution><id>gen</id><configuration><arguments><argument>gen.sh"
                                + "</argument></arguments></configuration></execution></executions>"),
                "protoc a.proto\n");

        assertThat(only("package.protobuf-compiler").note()).as("read").contains("gen.sh:1");
        assertThat(only("package.protobuf-compiler").line())
                .as("where the pom names the shell")
                .isPositive();
        assertThat(detect().unplaced())
                .as("the image has bash")
                .noneMatch(u -> u.note().contains("runs bash"));
    }

    /** Harm prevented: a function of a program's name hides that the program is run. */
    @Test
    void aProgramRunPastAFunctionOfItsNameIsNamed() throws IOException {
        scriptRun(
                exec("./gen.sh"),
                "#!/bin/bash\ngit() { command git \"$@\"; }\ngit status\n"
                        + "zip() { echo; }\nzip x\n");

        assertThat(only("package.git").note()).as("behind command").contains("gen.sh:2");
        assertThat(detect().findings())
                .as("a function alone needs nothing")
                .noneMatch(x -> x.key().equals("package.zip"));
    }

    /** Harm prevented: another file than the build runs is read for what the build needs. */
    @ParameterizedTest
    @ValueSource(strings = {"/opt/generators", "${generators}"})
    void aScriptInADirectoryOutsideIsNotTheCheckouts(String directory) throws IOException {
        scriptRun(
                exec("./gen.sh")
                        .replace(
                                "<arguments>",
                                "<workingDirectory>"
                                        + directory
                                        + "</workingDirectory><arguments>"),
                "#!/bin/sh\nprotoc a\n");

        assertThat(detect().findings())
                .as("not the checkout's gen.sh")
                .noneMatch(x -> x.key().equals("package.protobuf-compiler"));
        assertThat(detect().unplaced())
                .as("named")
                .anyMatch(u -> u.note().startsWith("exec-maven-plugin runs ./gen.sh in a dir"));
    }

    /** Harm prevented: a script for python that Ant runs is passed over without a word. */
    @Test
    void aScriptOfAnotherLanguageAntrunRunsIsNamedWithItsProgram() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                antrun("<exec executable='python3'><arg value='gen.py'/></exec>")))
                .pom("gen.py", "import os\n");

        assertThat(only("package.python3").line()).as("its program").isPositive();
        assertThat(notesOnScripts()).as("and that it is not read").hasSize(1);
    }

    /** Harm prevented: the build fails on a program only Ant runs, and nothing had named it. */
    @Test
    void aProgramAntrunRunsIsNamedAsExecsIs() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        antrun("<exec executable='protoc'/>\n<exec executable='flatc'/>")));

        assertThat(only("package.protobuf-compiler").line()).as("the exec's line").isPositive();
        assertThat(detect().unplaced())
                .as("the one no package is known for")
                .filteredOn(u -> u.note().startsWith("maven-antrun-plugin runs "))
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.note())
                                    .as("the plugin and its program")
                                    .startsWith("maven-antrun-plugin runs flatc, which no package");
                            assertThat(u.failure()).as("as exec-maven-plugin's").isTrue();
                            assertThat(u.line()).as("the exec's line").isPositive();
                        });
    }

    /** Harm prevented: the draft asks for a program the task never runs or already has. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<exec dir='x'/>",
                "<exec executable='cmd' os='Windows 10,Windows 11'/>",
                "<exec executable='cp'/>",
                "<exec executable='jar'/>",
                "<exec executable='/usr/bin/jar'/>",
                "<exec executable='${java.home}/bin/jar'/>",
                "<exec executable='configure' dir='${project.build.directory}/x'"
                        + " resolveexecutable='true'/>"
            })
    void whatAntrunNeedsNoPackageForIsNotNamed(String target) throws IOException {
        f.pom("pom.xml", project("child", antrun(target)));

        assertThat(notesOn("maven-antrun-plugin")).as("said of %s", target).isEmpty();
    }

    /** Harm prevented: a program run on Linux or beside the build's own output goes unsaid. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<exec executable='make' os='Linux,Mac OS X'/>",
                "<exec executable='make' dir='${project.build.directory}/x'"
                        + " resolveexecutable='true'/>"
            })
    void aProgramAntrunRunsOnLinuxIsNamed(String target) throws IOException {
        f.pom("pom.xml", project("child", antrun(target)));

        assertThat(only("package.make").line()).as("said of %s", target).isPositive();
    }

    /** Harm prevented: a script run beside the build's output is passed over without a word. */
    @Test
    void aScriptAntrunRunsFromTheOutputIsNamedAsNotRead() throws IOException {
        f.pom(
                        "pom.xml",
                        project(
                                "child",
                                antrun(
                                        "<exec executable='perl' resolveexecutable='true'"
                                                + " dir='${project.build.directory}'>"
                                                + "<arg value='${project.basedir}/gen.pl'/></exec>")))
                .pom("gen.pl", "print 1;\n");

        assertThat(notesOnScripts()).as("the checkout's script").hasSize(1);
    }

    /** Harm prevented: a macro's parameter is reported as a program of that name. */
    @Test
    void aProgramAMacroNamesIsNamedAsNotFilledIn() throws IOException {
        f.pom("pom.xml", project("child", antrun("<exec executable='@{tool}'/>")));

        assertThat(detect().unplaced())
                .as("a remark, never a failure")
                .filteredOn(u -> u.note().startsWith("maven-antrun-plugin runs @{tool}, which"))
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.note())
                                    .as("why it is not known")
                                    .contains("nothing read fills in");
                            assertThat(u.failure()).as("only a remark").isFalse();
                        });
    }

    /** Harm prevented: the draft asks for a package of the JDK it already names. */
    @Test
    void aProgramOfTheJdkExecRunsIsNotNamed() throws IOException {
        f.pom("pom.xml", project("child", exec("javac", "A.java")));

        assertThat(notesOn("exec-maven-plugin")).as("the JDK brings it").isEmpty();
    }

    /** Harm prevented: a program the build makes itself is named as one it will lack. */
    @Test
    void whatTheBuildMakesItselfIsNotNamedAsMissing() throws IOException {
        f.pom("pom.xml", project("child", exec("${project.build.directory}/app")));

        assertThat(detect().unplaced())
                .as("not there before the build")
                .noneMatch(u -> u.note().contains("target/app"));
    }

    /** Harm prevented: a script only Ant's own properties name is passed over without a word. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<exec executable='${shell}'><arg value='gen.sh'/></exec>",
                "<exec executable='bash'><arg value='${shell}'/></exec>"
            })
    void aScriptAPropertyOfAntNamesIsNamedAsNotRead(String target) throws IOException {
        scriptRun(antrun(target), "#!/bin/bash\nprotoc a.proto\n");

        assertThat(detect().unplaced())
                .as("said of %s", target)
                .anyMatch(u -> u.note().startsWith("maven-antrun-plugin runs ${shell}, which"));
    }

    /** Harm prevented: a program is guessed to be a package, or noise hides the one that is not. */
    @Test
    void onlyProgramsNoPackageIsKnownForAreNamedInOneRemark() throws IOException {
        scriptRun(
                exec("./gen.sh"),
                """
                #!/usr/bin/env bash
                build() {
                  echo "a
                  notaprogram b" | sed s/a/b/ >out 2>&1
                }
                function clean { rm -rf out; }
                files=(one two
                  three)
                local more=() named; grep -f <(echo x) notafile
                A=`uname \\
                  -s`${1%% * x}${B:-a; b}
                case "$1" in
                  -h|--help) usage=1 ;;
                  fast)
                    thrift --gen java a.thrift
                    ;;
                  *) build;;
                esac
                if [[ -n $A && $B == c ]]; then clean; fi
                for ((i = 0; i < 3; i++)); do build; done
                ((i++))
                for f in "${files[@]}"; do sudo env X=1 flatc "$f" &>/dev/null; done
                while read -r line; do :; done < <(./mvnw -q help:evaluate)
                command -v capnp >/dev/null || exit 1
                cat <<EOF
                buf generate
                EOF
                V=$(date +%s) "$JAVA_HOME/bin/java" -version
                """);

        assertThat(notesOnScripts())
                .as("one remark for the script")
                .singleElement()
                .satisfies(
                        u ->
                                assertThat(u.note())
                                        .as("its unknown programs, each with its line")
                                        .contains(
                                                "which runs thrift (gen.sh:15), sudo (gen.sh:22),"
                                                        + " flatc (gen.sh:22); no package"));
        assertThat(detect().findings())
                .as("never as a package")
                .noneMatch(x -> x.key().matches("package\\.(thrift|flatc|sudo)"));
    }

    /** Harm prevented: what a script runs through another is left unsaid, or read for ever. */
    @Test
    void aScriptInAScriptIsReadOnce() throws IOException {
        scriptRun(
                exec("./gen.sh"), "#!/bin/sh\n. ./lib.sh\nhelp\nbash tools/b.sh\n./gen.sh again\n");
        f.pom("lib.sh", "help() { curl x; }\n")
                .pom("tools/b.sh", "./gen.sh\nthrift a\nbash tools/b.sh\nsh -c 'zip a b'\n");

        assertThat(only("package.curl").note()).as("sourced").contains("lib.sh:1");
        assertThat(only("package.zip").note()).as("called").contains("tools/b.sh:4");
        assertThat(notesOnScripts())
                .as("thrift alone is unknown, help is a function")
                .singleElement()
                .satisfies(u -> assertThat(u.note()).contains("thrift (tools/b.sh:2); no"));
    }

    /** Harm prevented: a path after a sourced cd is looked for where the script does not run. */
    @Test
    void aSourcedCdMovesTheScript() throws IOException {
        scriptRun(exec("./gen.sh"), "#!/bin/sh\n. ./env.sh\n./child.sh\n");
        f.pom("env.sh", "cd tools\n").pom("tools/child.sh", "#!/bin/sh\nthrift\n");

        assertThat(notesOnScripts())
                .as("not read, never missing")
                .singleElement()
                .satisfies(u -> assertThat(u.note()).contains("./child.sh (gen.sh:3); what"));
    }

    /** Harm prevented: a script that is not read is passed over without a word. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "./gen.py | #!/usr/bin/env python3~import os | a script for python3 | false",
                "python3 gen.py | import os | a script for python3 | false",
                "./gen.sh | protoc a | names no shell | false",
                "./gen.sh | #!/bin/sh~$TOOL a | runs $TOOL (gen.sh:2); what a variable names, | false",
                "./gen.sh | #!/bin/sh~cd x~./b.sh | runs ./b.sh (gen.sh:3); what | false",
                "./gen.sh | #!/bin/sh~python3 \"$G\" | runs $G (gen.sh:2); | false",
                "./gen.sh | #!/bin/sh~python3 -m pip; python3 no.py | no.py, which is missing | true",
                "./gen.sh | #!/bin/sh~echo it's | never closed | false",
                "./gen.sh | #!/bin/sh~./b.sh | b.sh, which is missing | true",
                "./gen.missing | | gen.missing, which is missing | true"
            })
    void aScriptNotReadIsNamed(String command, String script, String why, boolean failure)
            throws IOException {
        String[] words = command.split(" ");
        f.pom(
                "pom.xml",
                project("child", exec(words[0], Arrays.copyOfRange(words, 1, words.length))));
        if (script != null) {
            f.pom(words[words.length - 1], script.replace("~", "\n") + "\n");
        }

        assertThat(detect().unplaced())
                .as("said of %s", script)
                .filteredOn(u -> u.note().startsWith("exec-maven-plugin runs "))
                .singleElement()
                .satisfies(
                        u -> {
                            assertThat(u.note()).contains(why);
                            assertThat(u.failure()).as("cannot be read").isEqualTo(failure);
                        });
    }
}
