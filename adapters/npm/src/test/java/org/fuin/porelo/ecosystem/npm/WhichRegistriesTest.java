package org.fuin.porelo.ecosystem.npm;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Detection;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Harm prevented: a token in the answer, or a registry the build cannot reach. */
class WhichRegistriesTest {
    private static final String TOKEN = "invented-s3cret";

    @TempDir Path root;
    private Fixture f;

    @BeforeEach
    void folders() throws IOException {
        f = new Fixture(root).write("package.json", "{}");
    }

    private List<String> keys() {
        return f.detect().findings().stream().map(Finding::key).toList();
    }

    @Test
    void aTokenIsAnsweredNowhere() throws IOException {
        String npmrc =
                "@corp:registry=https://user:%1$s@npm.corp.example/x/?key=%1$s\n"
                        + "//npm.corp.example/x/:_authToken=%1$s\n"
                        + "//user:%1$s@other.example/:_password=\"%1$s\"\n"
                        + "//bad host/%1$s/:_auth=%1$s\n"
                        + "_authToken=%1$s\n"
                        + "registry=${WHERE}/%1$s\n";
        String yarnrc =
                "npmAuthToken: %1$s\nnpmRegistryServer: '${WHERE}/%1$s'\n"
                        + "npmScopes:\n  corp:\n    npmRegistryServer: https://y.example/\n"
                        + "    npmAuthIdent: user:%1$s\n"
                        + "npmRegistries:\n  //z.example/npm:\n    npmAuthToken: %1$s\n";
        f.write(".npmrc", npmrc.formatted(TOKEN))
                .home(".npmrc", npmrc.formatted(TOKEN))
                .write(".yarnrc.yml", yarnrc.formatted(TOKEN))
                .home(".yarnrc.yml", yarnrc.formatted(TOKEN));

        Detection npm = f.detect();
        f.write("yarn.lock", "__metadata:\n  version: 8\n");
        Detection yarn = f.detect();

        assertThat(npm.toString() + yarn).as("both answers whole").doesNotContain(TOKEN);
        assertThat(npm.findings())
                .extracting(Finding::key)
                .as("the credentials by their registry alone")
                .contains(
                        "host.npm.corp.example",
                        "credential.npm.corp.example/x/",
                        "credential.other.example/",
                        "unknown.host..npmrc:6");
        assertThat(yarn.findings())
                .extracting(Finding::key)
                .contains("host.y.example", "credential.y.example/", "credential.z.example/npm/");
    }

    @Test
    void theCheckoutsRegistryCountsBeforeThePersonsAndIsNotDeclared() throws IOException {
        f.write(".npmrc", "registry=https://ours.example/npm/\n")
                .home(
                        ".npmrc",
                        "registry = https://mine.example/\n"
                                + "@corp:registry = \"https://corp.example/npm/\" \n"
                                + "@other.x:registry=https://corp.example/npm/ ; the same\n");

        assertThat(keys())
                .contains(
                        "host.ours.example",
                        "host.corp.example",
                        "repository.corp",
                        "extension.scopes.corp")
                .doesNotContain("host.mine.example", "host.registry.npmjs.org", "repository.npm");
        assertThat(f.found("repository.corp").value()).isEqualTo("https://corp.example/npm/");
        assertThat(f.found("repository.corp").origin()).isEqualTo(Finding.Origin.YOURS);
        assertThat(f.found("extension.scopes.corp").value()).isEqualTo("@corp,@other.x");
    }

    @Test
    void withoutASettingItIsTheToolsOwn() throws IOException {
        assertThat(f.found("repository.npm").value()).isEqualTo("https://registry.npmjs.org/");

        f.write("yarn.lock", "# yarn lockfile v1\n");
        assertThat(f.found("repository.npm").value()).isEqualTo("https://registry.yarnpkg.com/");

        f.write("yarn.lock", "__metadata:\n  version: 8\n")
                .home(".npmrc", "registry=https://mine.example/\n");
        assertThat(keys())
                .as("a Yarn that reads no .npmrc")
                .contains("host.registry.yarnpkg.com")
                .doesNotContain("repository.npm", "host.mine.example");
    }

    /** Harm prevented: a scope's packages stop at the registry Yarn takes them from. */
    @Test
    void aScopeWithoutAServerIsTakenFromYarnsOwnRegistry() throws IOException {
        f.write("yarn.lock", "__metadata:\n  version: 8\n")
                .write(".yarnrc.yml", "npmRegistryServer: https://ours.example/\n")
                .home(".yarnrc.yml", "npmScopes:\n  corp:\n    npmAuthToken: " + TOKEN + "\n")
                .home(".npmrc", "//mine.example/:_authToken=" + TOKEN + "\n");

        assertThat(keys())
                .contains(
                        "host.ours.example",
                        "host.registry.yarnpkg.com",
                        "credential.registry.yarnpkg.com/")
                .doesNotContain("credential.ours.example/")
                .as("a file this Yarn does not read")
                .doesNotContain("credential.mine.example/");
    }

    @Test
    void theFirstYarnsOwnFileCountsAfterEveryNpmrc() throws IOException {
        f.write("yarn.lock", "# yarn lockfile v1\n")
                .write(".yarnrc", "# ours\nregistry \"https://ours.example/\"\n")
                .home(
                        ".yarnrc",
                        "registry https://mine.example/\n"
                                + "\"@corp:registry\" \"https://corp.example/\"\n");
        assertThat(keys())
                .contains("host.ours.example", "host.corp.example", "repository.corp")
                .doesNotContain("host.mine.example", "host.registry.yarnpkg.com");

        f.home(".npmrc", "registry=https://npmrc.example/\n");
        assertThat(keys())
                .contains("host.npmrc.example", "repository.npm")
                .doesNotContain("host.ours.example");
    }

    @Test
    void pnpmsOwnFileNamesRegistriesTooButOnlyForAPnpmThatReadsThem() throws IOException {
        f.write("package.json", "{\"packageManager\": \"pnpm@10.0.0\"}")
                .write(
                        "pnpm-workspace.yaml",
                        "packages: [a]\nregistries:\n  default: https://d.example/\n"
                                + "  '@corp': https://c.example/\n")
                .write(".npmrc", "registry=https://ours.example/\n");

        assertThat(keys())
                .contains("host.d.example", "host.c.example")
                .doesNotContain("host.ours.example");
        assertThat(f.found("host.c.example").line()).isEqualTo(4);

        for (String other : List.of("pnpm@9.15.9", "nub@0.11.8", "npm@11.0.0")) {
            f.write("package.json", "{\"packageManager\": \"" + other + "\"}");
            assertThat(keys())
                    .as(other)
                    .contains("host.ours.example")
                    .doesNotContain("host.d.example", "host.c.example");
        }
    }

    /** Harm prevented: a build is refused at its registry, and nobody was told why. */
    @Test
    void aRegistryTheBrokerCannotServeYetIsNotedAtItsLine() throws IOException {
        f.write(".npmrc", "save=true\nregistry=https://ours.example/npm/\n")
                .home(".npmrc", "//ours.example/:_authToken=" + TOKEN + "\n");
        assertThat(f.detect().unplaced())
                .singleElement()
                .satisfies(note -> assertThat(note.file()).isEqualTo(".npmrc"))
                .satisfies(note -> assertThat(note.line()).isEqualTo(2));

        f.write("yarn.lock", "__metadata:\n  version: 8\n")
                .home(
                        ".yarnrc.yml",
                        "npmScopes:\n  corp:\n    npmRegistryServer: https://corp.example/\n"
                                + "    npmAuthToken: "
                                + TOKEN
                                + "\n");
        assertThat(f.detect().unplaced())
                .singleElement()
                .satisfies(note -> assertThat(note.file()).isEqualTo(".yarnrc.yml"))
                .satisfies(note -> assertThat(note.line()).isEqualTo(3));
    }

    /** Harm prevented: Porelo refuses the whole draft for one address it cannot declare. */
    @Test
    void anAddressNoRepositoryCanHaveIsNotDeclared() throws IOException {
        f.home(
                ".npmrc",
                "registry=http://plain.example/\n@a:registry=https://dots.example/a/../b/\n");

        assertThat(keys())
                .contains("host.plain.example", "host.dots.example")
                .noneMatch(key -> key.startsWith("repository."));
        assertThat(f.detect().unplaced()).as("said, not passed by").hasSize(2);
    }

    /** Harm prevented: Porelo refuses the whole draft for one host its file cannot hold. */
    @Test
    void aRegistryOnThisMachineIsUnknownAndNoHost() throws IOException {
        f.write(".npmrc", "registry=http://localhost:4873/\n");

        assertThat(keys()).doesNotContain("host.localhost");
        assertThat(f.found("unknown.host.localhost").unknown()).isTrue();
    }
}
