package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Harm prevented: a task without the app's window or page, or one a library makes a person pay. */
class WhichViewIsProposedTest {
    private static final String REACT = "{\"dependencies\": {\"react-dom\": \"19\"}}";

    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root);
    }

    @Test
    void aLibraryForNextProposesNoView() throws IOException {
        f.write("package.json", "{\"main\": \"a.js\", \"devDependencies\": {\"next\": \"16\"}}");

        assertThat(views()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "next, next.config.mjs",
        "nuxt, nuxt.config.ts",
        "@sveltejs/kit, src/app.html",
        "astro, astro.config.mjs",
        "react-scripts, public/index.html",
        "@angular/core, angular.json",
        "react-dom, index.html",
        "vue, public/index.html",
        "svelte, index.html",
        "solid-js, index.html",
        "preact, index.html"
    })
    void aPageIsKnownByItsLibraryAndItsOwnFile(String library, String file) throws IOException {
        f.write("package.json", "{\"devDependencies\": {\"" + library + "\": \"1\"}}")
                .write(file, "");

        assertThat(views()).containsExactly("true " + file + ":0");
    }

    @Test
    void electronOpensAWindowWhateverPagesItHas() throws IOException {
        f.write(
                        "package.json",
                        """
                        {"main": "main.js",
                         "dependencies": {"react-dom": "19"},
                         "devDependencies": {
                          "electron": "41"}}
                        """)
                .write("index.html", "");

        assertThat(views()).containsExactly("false package.json:4");
    }

    @Test
    void aLibraryThatOnlyTestsWithElectronProposesNoView() throws IOException {
        f.write("package.json", "{\"devDependencies\": {\"electron\": \"41\"}}");

        assertThat(views()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"peerDependencies\": {\"react-dom\": \"19\"}}",
                "{\"devDependencies\": {\"vite\": \"8\"}}",
                "{\"dependencies\": {\"express\": \"5\"}}"
            })
    void anIndexPageAloneIsNoSign(String manifest) throws IOException {
        f.write("package.json", manifest).write("index.html", "");

        assertThat(views()).isEmpty();
    }

    @Test
    void aComponentLibraryProposesNoView() throws IOException {
        f.write("package.json", REACT).write("src/index.html", "");

        assertThat(views()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"workspaces\": [\"libs/a\", \"./apps/*/\"]}",
                "{\"workspaces\": {\"packages\": [\"**/web\"]}}"
            })
    void aPageInAPackageTheRootNamesIsProposed(String manifest) throws IOException {
        f.write("package.json", manifest)
                .write("apps/web/package.json", REACT)
                .write("apps/web/index.html", "");

        assertThat(views()).containsExactly("true apps/web/index.html:0");
    }

    @Test
    void pnpmsOwnFileNamesPackagesAndLeavesSomeOut() throws IOException {
        f.write("package.json", "{}")
                .write("pnpm-workspace.yaml", "packages:\n  - 'apps/**'\n  - '!apps/old/**'\n")
                .write("apps/old/one/package.json", REACT)
                .write("apps/old/one/index.html", "")
                .write("other/package.json", REACT)
                .write("other/index.html", "");

        assertThat(views()).as("one left out, one not named").isEmpty();

        f.write("apps/new/one/package.json", REACT).write("apps/new/one/index.html", "");

        assertThat(views()).containsExactly("true apps/new/one/index.html:0");
    }

    @Test
    void ofSeveralPackagesOneThatNeedsABrowserDecides() throws IOException {
        f.write("package.json", "{\"workspaces\": [\"*\"]}")
                .write(
                        "a/package.json",
                        "{\"main\": \"m.js\", \"dependencies\": {\"electron\": \"41\"}}")
                .write("b/package.json", REACT)
                .write("b/index.html", "");

        assertThat(views()).containsExactly("true b/index.html:0");
    }

    @Test
    void aFrameworksOwnDebugPageProposesNoView() throws IOException {
        f.write("package.json", "{\"private\": true, \"workspaces\": [\"*/*\"]}")
                .write("packages/vue/package.json", "{\"name\": \"vue\"}")
                .write(
                        "private/debug/package.json",
                        "{\"devDependencies\": {\"vue\": \"workspace:*\"}}")
                .write("private/debug/index.html", "");

        assertThat(views()).isEmpty();
    }

    @Test
    void anAppBesideItsLibrariesKeepsItsView() throws IOException {
        f.write("package.json", "{\"private\": true, \"workspaces\": [\"*\"]}")
                .write("board/package.json", "{\"name\": \"@a/board\", \"main\": \"b.js\"}")
                .write(
                        "app/package.json",
                        "{\"private\": true, \"dependencies\":"
                                + " {\"@a/board\": \"workspace:*\", \"react-dom\": \"19\"}}")
                .write("app/index.html", "");

        assertThat(views()).containsExactly("true app/index.html:0");
    }

    @Test
    void aLibraryForElectronProposesNoView() throws IOException {
        f.write(
                "package.json",
                "{\"main\": \"a.js\", \"peerDependencies\": {\"electron\": \">=9\"},"
                        + " \"devDependencies\": {\"electron\": \"41\"}}");

        assertThat(views()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "examples/a",
                "test/fixtures/a",
                "docs",
                "playgrounds/a",
                "online-playground",
                "template-react"
            })
    void aPackageThatIsNotTheProgramProposesNoView(String folder) throws IOException {
        f.write("package.json", "{\"workspaces\": [\"**\"]}")
                .write(folder + "/package.json", REACT)
                .write(folder + "/index.html", "");

        assertThat(views()).isEmpty();
    }

    @Test
    void aBrokenPackageAndALinkOutOfTheCheckoutArePassedBy() throws IOException {
        f.write("package.json", "{\"workspaces\": [\"*\", \"[\", \"../home/*\"]}")
                .write("broken/package.json", "{")
                .home("app/package.json", REACT)
                .home("app/index.html", "");
        Files.createSymbolicLink(f.checkout.resolve("linked"), f.home.resolve("app"));

        assertThat(views()).isEmpty();
    }

    private List<String> views() {
        return f.detect().findings().stream()
                .filter(one -> one.part() == Finding.Part.VIEW)
                .map(one -> one.value() + " " + one.file() + ":" + one.line())
                .toList();
    }
}
