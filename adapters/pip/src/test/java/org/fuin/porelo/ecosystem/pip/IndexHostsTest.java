package org.fuin.porelo.ecosystem.pip;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.Unplaced;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: an installation stops on a host nobody named, or a login reaches the answer. */
class IndexHostsTest {
    @TempDir Path root;
    private Checkout c;

    @BeforeEach
    void checkout() throws IOException {
        c = new Checkout(root);
    }

    /** Harm prevented: a user and password written into an index's address leak into the draft. */
    @Test
    void anIndexWithALoginAnswersItsHostOnly() throws IOException {
        c.write(
                        "requirements.txt",
                        """
                        # https://comment.example.org
                        --extra-index-url https://builder:inv@ented@index.example.org:8443/simple
                        tool @ https://token:invented-too@files.example.org/tool.whl?sig=inventedsig
                        """)
                .pipConf(
                        "[global]\nindex-url = https://me:invented-mine@mine.example.org/simple\n");

        Detection found = c.detect();

        assertThat(c.keys())
                .as("each host")
                .contains("host.index.example.org", "host.files.example.org")
                .doesNotContain("host.comment.example.org");
        Finding index = c.one("repository.index-simple");
        assertThat(index.value())
                .as("the address without its login")
                .isEqualTo("https://mine.example.org/");
        assertThat(index.note())
                .as("how the person records it")
                .contains("packages@https://mine.example.org/ ");
        assertThat(found.toString())
                .as("nothing of any login")
                .doesNotContain("ented", "builder", "me:", "token");
        assertThat(c.leftOutAt("requirements.txt"))
                .as("a login a task cannot send yet, at its line")
                .anySatisfy(
                        one -> {
                            assertThat(one.line()).isEqualTo(2);
                            assertThat(one.note()).contains("index.example.org", "cannot send");
                        });
    }

    /** Harm prevented: a password with a slash in it is cut in two and half of it answered. */
    @Test
    void anAddressWhoseLoginHoldsASlashIsNotDeclared() throws IOException {
        c.write("requirements.txt", "")
                .pipConf(
                        "[global]\nindex-url = https://b.ob:12/invented@mine.example.org/simple\n");

        assertThat(c.detect().toString()).as("no part of it").doesNotContain("invented");
        assertThat(c.leftOutAt(".config/pip/pip.conf")).as("said instead").hasSize(1);
    }

    @Test
    void requirementsAreFollowedAndTheirLinesReadAsPipDoes() throws IOException {
        c.write(
                        "requirements.txt",
                        """
                        -r deps/more.txt
                        -r ../outside.txt
                        -r requirements.txt
                        --find-links=https://links.example.org/ --trusted-host x
                        --index-url \\
                          https://continued.example.org/simple
                        -e git+https://git.example.org/a/b.git@v1#egg=b
                        """)
                .write("deps/more.txt", "-c https://limits.example.org/constraints.txt # why\n")
                .write("requirements/dev.txt", "-i https://${HOST}/simple\n")
                .write(root.resolve("outside.txt"), "-i https://outside.example.org/\n");

        assertThat(c.keys())
                .as("every host the files name")
                .contains(
                        "host.links.example.org",
                        "host.continued.example.org",
                        "host.git.example.org",
                        "host.limits.example.org")
                .doesNotContain("host.outside.example.org");
        assertThat(c.one("host.continued.example.org").line())
                .as("the line it starts on")
                .isEqualTo(5);
        assertThat(c.leftOutAt("requirements/dev.txt"))
                .as("a host only the environment knows")
                .singleElement()
                .satisfies(one -> assertThat(one.line()).isEqualTo(1));
    }

    @Test
    void theProjectFileNamesItsIndexesAndItsLinksAreNone() throws IOException {
        c.write(
                "pyproject.toml",
                """
                [project]
                dependencies = ["a", "b @ git+https://direct.example.org/b"]
                [project.urls]
                url = "https://docs.example.org"
                [tool.uv]
                extra-index-url = ["https://extra.example.org/simple"]
                [[tool.uv.index]]
                name = "whl"
                url = "https://download.example.org/whl"
                publish-url = "https://publish.example.org/"
                [tool.uv.sources]
                b = { git = "https://sources.example.org/b" }
                [tool.poetry]
                homepage = "https://home.example.org"
                [tool.poetry.urls]
                url = "https://bugs.example.org"
                [[tool.poetry.source]]
                url = "https://poetry.example.org/simple"
                [[tool.pdm.source]]
                url = "https://pdm.example.org/simple"
                """);

        assertThat(c.keys().stream().filter(key -> key.startsWith("host.")))
                .as("what an installation reaches, and nothing else")
                .containsExactlyInAnyOrder(
                        "host.direct.example.org",
                        "host.extra.example.org",
                        "host.download.example.org",
                        "host.sources.example.org",
                        "host.poetry.example.org",
                        "host.pdm.example.org",
                        "host.pypi.org",
                        "host.files.pythonhosted.org");
        assertThat(c.one("host.download.example.org").line()).as("its line").isEqualTo(9);
        assertThat(c.one("host.download.example.org").note())
                .as("what is not possible yet")
                .contains("cannot send");
    }

    @Test
    void eachLockNamesItsHosts() throws IOException {
        c.write("requirements.txt", "")
                .write(
                        "uv.lock",
                        "version = 1\nsource = { registry = \"https://uv.example.org/simple\" }\n")
                .write("poetry.lock", "[package.source]\nurl = \"https://poetry.example.org/s\"\n")
                .write("pylock.toml", "index = \"https://pip.example.org/simple/\"\n")
                .write(
                        "Pipfile.lock",
                        "{\"_meta\": {\"sources\": [\n{\"url\": \"https://pipenv.example.org/s\"}]}}");

        assertThat(c.keys())
                .as("a host of each")
                .contains(
                        "host.uv.example.org",
                        "host.poetry.example.org",
                        "host.pip.example.org",
                        "host.pipenv.example.org");
        assertThat(c.one("host.uv.example.org").line()).as("its line").isEqualTo(2);
        assertThat(c.one("host.pipenv.example.org").line()).as("its line").isEqualTo(2);
    }

    /** Harm prevented: a package a project takes from an address of its own is out of reach. */
    @Test
    void aDirectReferenceNeedsNoBlanksAndItsLoginStaysOut() throws IOException {
        c.write(
                        "pyproject.toml",
                        """
                        [project]
                        dependencies = ["a@https://one.example.org/a.whl",
                          "b[x]@ git+https://builder:invented@two.example.org/b"]
                        [tool.uv]
                        dev-dependencies = ["c@git+https://three.example.org/c"]
                        """)
                .write(
                        "setup.cfg",
                        """
                        [options]
                        install_requires =
                            d@https://four.example.org/d.whl
                        [options.extras_require]
                        test = e @ https://five.example.org/e.whl
                        """);

        assertThat(c.keys())
                .as("the host of each")
                .contains(
                        "host.one.example.org",
                        "host.two.example.org",
                        "host.three.example.org",
                        "host.four.example.org",
                        "host.five.example.org");
        assertThat(c.one("host.four.example.org").line()).as("its line").isEqualTo(3);
        assertThat(c.detect().toString()).as("no login").doesNotContain("invented", "builder");
    }

    @Test
    void anOptionsValueMayStandRightBehindIt() throws IOException {
        c.write(
                        "requirements.txt",
                        """
                        -rdeps/base.txt
                        -ihttps://index.example.org/simple
                        -fhttps://links.example.org/l
                        -egit+https://git.example.org/a#egg=a
                        -c "deps/limits.txt"
                        """)
                .write("deps/base.txt", "a @ https://base.example.org/a.whl\n")
                .write("deps/limits.txt", "b @ https://limits.example.org/b.whl\n");

        assertThat(c.keys())
                .as("as pip reads each")
                .contains(
                        "host.base.example.org",
                        "host.index.example.org",
                        "host.links.example.org",
                        "host.git.example.org",
                        "host.limits.example.org");
        assertThat(c.leftOutAt("requirements.txt")).as("nothing is missing").isEmpty();
    }

    /** Harm prevented: hosts are missing, and nobody hears that a file was not read. */
    @Test
    void aRequirementsFileThatIsNotReadIsNamedAtItsLine() throws IOException {
        c.write("requirements.txt", "a\n-r gone.txt\n-c ../outside.txt\n")
                .write(root.resolve("outside.txt"), "-i https://outside.example.org/\n");

        assertThat(c.leftOutAt("requirements.txt"))
                .as("one that is not there, one outside")
                .extracting(Unplaced::line)
                .containsExactly(2, 3);
    }

    /** Harm prevented: a build stops on an address the draft never mentioned. */
    @Test
    void anAddressNoRuleOpensIsNamedWithoutItsUser() throws IOException {
        c.write("requirements.txt", "a\nb @ git+ssh://someone@ssh.example.org/b\n")
                .write("requirements-dev.txt", "b @ git+someone@z.example.org:b/b.git\\n")
                .write(
                        "pyproject.toml",
                        "[tool.uv.sources]\nc = { git = \"ssh://someone@x.example.org/c\" }\n")
                .write(
                        "uv.lock",
                        "source = { git = \"git://someone@y.example.org/d\" }\n".repeat(3));

        for (String file :
                List.of("requirements.txt", "requirements-dev.txt", "pyproject.toml", "uv.lock")) {
            assertThat(c.leftOutAt(file))
                    .as("said once in %s", file)
                    .singleElement()
                    .satisfies(one -> assertThat(one.note()).contains("cannot be opened"));
        }
        assertThat(c.leftOutAt("requirements.txt").getFirst().line()).as("its line").isEqualTo(2);
        assertThat(c.detect().toString()).as("no user").doesNotContain("someone");
    }

    /** Harm prevented: the user of a login with a slash in its password is answered as a host. */
    @Test
    void aLoginCutInTwoIsNoHostAndATagIsNoLogin() throws IOException {
        c.write("requirements.txt", "-i https://john.doe:12/pw@idx.example.org/simple\n")
                .write("uv.lock", "url = \"https://john.doe:12/pw@idx.example.org/a\"\n")
                .write("requirements-dev.txt", "-e git+https://git.example.org/repo@tag\n");

        assertThat(c.detect().toString()).as("no part of it").doesNotContain("john", "pw");
        assertThat(c.leftOutAt("requirements.txt")).as("said instead").hasSize(1);
        assertThat(c.leftOutAt("uv.lock")).as("said instead").hasSize(1);
        assertThat(c.keys()).as("a tag behind a repository").contains("host.git.example.org");
    }

    @Test
    void aLockSaysOnceThatAHostIsNotKnown() throws IOException {
        c.write("uv.lock", "url = \"https://localhost:8080/a.whl\"\n".repeat(500))
                .write("requirements.txt", "");

        assertThat(c.leftOutAt("uv.lock")).as("not for each package").hasSize(1);
    }

    /** Harm prevented: hosts uv does not ask are opened, and those it asks are not. */
    @Test
    void aUvTomlStandsForTheProjectFilesOwnSettings() throws IOException {
        c.write(
                        "pyproject.toml",
                        """
                        [tool.uv]
                        required-version = "==0.1.1"
                        extra-index-url = ["https://ignored.example.org/simple"]
                        [tool.uv.sources]
                        a = { url = "https://source.example.org/a.whl" }
                        """)
                .write(
                        "uv.toml",
                        """
                        required-version = "==0.2.2"
                        find-links = ["https://links.example.org/l"]
                        [[index]]
                        url = "https://index.example.org/simple"
                        """);

        assertThat(c.keys())
                .as("as uv reads both")
                .contains(
                        "host.links.example.org",
                        "host.index.example.org",
                        "host.source.example.org")
                .doesNotContain("host.ignored.example.org");
        assertThat(c.one("host.index.example.org").file()).as("where").isEqualTo("uv.toml");
        assertThat(c.one("uv.version").value()).as("the version uv holds to").isEqualTo("==0.2.2");
    }

    /** Harm prevented: a build waits minutes for an index the draft never mentioned. */
    @Test
    void anIndexAToxIniSetsIsNamedAtItsLine() throws IOException {
        c.write("requirements.txt", "")
                .write(
                        "tox.ini",
                        """
                        [tox]
                        set_env = PIP_INDEX_URL=https://tox.example.org/simple
                        [testenv]
                        setenv =
                            MY_PIP_INDEX_URL = https://my.example.org/simple
                            # why
                            PIP_EXTRA_INDEX_URL=https://extra.example.org/simple
                            py312,py313: PIP_FIND_LINKS = https://links.example.org/l
                            DOCS_URL = https://docs.example.org
                        [testenv:lint]
                        set_env = PIP_INDEX_URL=https://lint.example.org/simple
                        """);

        assertThat(c.keys().stream().filter(key -> key.endsWith(".example.org")))
                .as("those pip reads in an environment of tox's, and no other")
                .containsExactlyInAnyOrder(
                        "host.extra.example.org",
                        "host.links.example.org",
                        "host.lint.example.org");
        assertThat(c.one("host.extra.example.org").file()).as("its file").isEqualTo("tox.ini");
        assertThat(c.one("host.extra.example.org").line()).as("its line").isEqualTo(7);
    }

    /** Harm prevented: the same, and nobody hears that the address went unread. */
    @Test
    void anAddressThatStandsWholeInAVariableIsSaidAtItsLine() throws IOException {
        c.write(
                "requirements.txt",
                """
                --index-url ${INDEX_URL}
                --extra-index-url=${EXTRA}/simple
                -f "${LINKS}"
                --find-links ./wheels
                -r ${MORE}.txt
                """);

        assertThat(c.leftOutAt("requirements.txt"))
                .as("the two indexes and the links, and no local folder")
                .filteredOn(one -> one.note().contains("in a variable"))
                .extracting(Unplaced::line)
                .containsExactly(1, 2, 3);
    }

    /** Harm prevented: a build stops at an index of tox's, and nobody hears that it went unread. */
    @Test
    void anAddressAToxIniTakesFromElsewhereIsSaidAtItsLine() throws IOException {
        c.write("requirements.txt", "")
                .write(
                        "tox.ini",
                        """
                        [testenv]
                        set_env =
                            PIP_INDEX_URL = {[vars]index_url}
                            PIP_EXTRA_INDEX_URL = {env:EXTRA}
                            PIP_FIND_LINKS = {toxinidir}/wheels
                        """);

        assertThat(c.leftOutAt("tox.ini"))
                .as("the two indexes, and no local folder")
                .filteredOn(one -> one.note().contains("in a variable"))
                .extracting(Unplaced::line)
                .containsExactly(3, 4);
    }
}
