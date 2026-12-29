package org.fuin.porelo.ecosystem.flutter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.flutter.Fixture.USES_FLUTTER;
import static org.fuin.porelo.ecosystem.flutter.Fixture.pubspec;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a task without the app's window, or one a library makes a person pay for. */
class WhichViewIsProposedTest {
    private static final String LINUX = "linux/CMakeLists.txt";
    private static final String WEB = "web/index.html";
    private static final String FLUTTER = pubspec("^3.4.0") + USES_FLUTTER;

    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root);
    }

    @Test
    void aPluginWithALinuxFolderProposesNoView() throws IOException {
        f.file("pubspec.yaml", FLUTTER + "flutter:\n  plugin:\n    platforms: {linux: {}}\n")
                .file(LINUX, "");

        assertThat(views()).as("a plugin opens no window").isEmpty();
        assertThat(f.keys()).as("but builds one's code").contains("package.cmake");
    }

    @Test
    void anAppWithALinuxFolderOpensAWindowAlsoWhenItHasAPage() throws IOException {
        f.file("pubspec.yaml", FLUTTER).file(LINUX, "").file(WEB, "");

        assertThat(views()).containsExactly("false linux/CMakeLists.txt:0");
    }

    @Test
    void anAppWithAPageAloneNeedsABrowser() throws IOException {
        f.file("pubspec.yaml", FLUTTER).file(WEB, "");

        assertThat(views()).containsExactly("true web/index.html:0");
    }

    @Test
    void ofSeveralAppsOneThatNeedsABrowserDecides() throws IOException {
        f.file("pubspec.yaml", FLUTTER + "workspace: [a, b]\n")
                .file("a/pubspec.yaml", FLUTTER)
                .file("a/" + LINUX, "")
                .file("b/pubspec.yaml", FLUTTER)
                .file("b/" + WEB, "");

        assertThat(views()).containsExactly("true b/web/index.html:0");
    }

    @Test
    void aPackagesExampleProposesNoView() throws IOException {
        f.file("pubspec.yaml", FLUTTER)
                .file("example/pubspec.yaml", FLUTTER)
                .file("example/" + LINUX, "")
                .file("example/" + WEB, "");

        assertThat(views()).isEmpty();
    }

    @Test
    void aDevToolsExtensionProposesNoView() throws IOException {
        f.file("pubspec.yaml", FLUTTER + "  devtools_extensions: ^0.4.0\n").file(WEB, "");

        assertThat(views()).isEmpty();
    }

    @Test
    void aDartPackageProposesNoView() throws IOException {
        f.file("pubspec.yaml", pubspec("^3.4.0")).file(WEB, "");

        assertThat(views()).as("alone").isEmpty();

        f.file("pubspec.yaml", pubspec("^3.4.0") + "workspace: [app]\n")
                .file("app/pubspec.yaml", FLUTTER);

        assertThat(views()).as("beside a Flutter package").isEmpty();
    }

    private List<String> views() {
        return f.detect().findings().stream()
                .filter(one -> one.part() == Finding.Part.VIEW)
                .map(one -> one.value() + " " + one.file() + ":" + one.line())
                .toList();
    }
}
