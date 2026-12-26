package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Harm prevented: a module's container is refused in a task without a word before, since another
 * module of the project brings Testcontainers in.
 */
class ModuleContainerImagesTest extends DetectionCase {
    private static final String STARTS =
            """
            import org.testcontainers.containers.PostgreSQLContainer;
            class ShopTest { Object o = new PostgreSQLContainer<>("postgres:16"); }
            """;
    private static final String SUPPORT = "container unknown support/pom.xml:6";
    private static final String NAMED =
            "container.postgres:16=postgres:16 shop/src/test/java/ShopTest.java:2";

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "<scope>test</scope>",
                "<scope>provided</scope>",
                "<type>test-jar</type><scope>test</scope>",
                "<optional>true</optional>"
            })
    void anImageIsNamedWhereAnotherModuleBringsTestcontainersIn(String how) throws IOException {
        modules("support", "shop");
        module("support", testcontainers(""));
        module("shop", on("support", how));
        shopTest(STARTS);

        assertThat(containers())
                .as("at its place in the module, beside the support module's own sources")
                .containsExactlyInAnyOrder(NAMED, SUPPORT);
    }

    @Test
    void anImageIsNamedOverSeveralModules() throws IOException {
        modules("shop", "middle", "support");
        module("shop", on("middle", "<scope>test</scope>"));
        module("middle", on("support", "<scope>runtime</scope>"));
        module("support", testcontainers("<scope>compile</scope>"));
        shopTest(STARTS);

        assertThat(containers())
                .as("whatever the order of the modules")
                .containsExactlyInAnyOrder(NAMED, SUPPORT);
    }

    @Test
    void aUseWhoseImageIsNotFoundIsUnknownAtTheDependencyThatBringsItIn() throws IOException {
        modules("support", "shop");
        module("support", testcontainers(""));
        module("shop", on("support", ""));
        shopTest("import org.testcontainers.junit.jupiter.Testcontainers;\nclass ShopTest { }");

        assertThat(containers())
                .as("said at the module, not passed by")
                .containsExactlyInAnyOrder("container unknown shop/pom.xml:6", SUPPORT);
    }

    @Test
    void anImageThatCannotBeReadIsUnknownAtItsLine() throws IOException {
        modules("support", "shop");
        module("support", testcontainers(""));
        module("shop", on("support", ""));
        shopTest(STARTS.replace("\"postgres:16\"", "image()"));

        assertThat(containers())
                .as("as in a module with the dependency of its own")
                .containsExactlyInAnyOrder(
                        "container unknown shop/src/test/java/ShopTest.java:2", SUPPORT);
    }

    @Test
    void aModuleWhoseTestsImportNothingOfTestcontainersIsNotSpokenOf() throws IOException {
        modules("support", "shop");
        module("support", testcontainers(""));
        module("shop", on("support", ""));
        shopTest("class ShopTest extends SupportTest { }");

        assertThat(containers()).as("it starts none itself").containsExactly(SUPPORT);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<scope>test</scope>",
                "<scope>provided</scope>",
                "<optional>true</optional>"
            })
    void whatMavenDoesNotHandOnBringsNothingIn(String how) throws IOException {
        modules("support", "shop");
        module("support", testcontainers(how));
        module("shop", on("support", ""));
        shopTest(STARTS);

        assertThat(containers()).as("the module's tests do not see it").containsExactly(SUPPORT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<scope>test</scope>", "<optional>true</optional>"})
    void aStepBetweenThatMavenDoesNotHandOnBringsNothingIn(String how) throws IOException {
        modules("support", "middle", "shop");
        module("support", testcontainers(""));
        module("middle", on("support", how));
        module("shop", on("middle", ""));
        shopTest(STARTS);

        assertThat(containers())
                .as("what the middle module keeps to itself")
                .containsExactly(SUPPORT);
    }

    @Test
    void aBomBringsNothingIn() throws IOException {
        modules("support", "shop");
        module("support", testcontainers("<type>pom</type>"));
        module("shop", on("support", ""));
        shopTest(STARTS);

        assertThat(containers()).as("it only names versions").isEmpty();
    }

    @Test
    void aContainerWithItsFullNameNeedsNoImport() throws IOException {
        modules("support", "shop");
        module("support", testcontainers(""));
        module("shop", on("support", ""));
        shopTest(
                """
                class ShopTest { Object o =
                    new org.testcontainers.containers.PostgreSQLContainer<>("postgres:16"); }
                """);

        assertThat(containers())
                .as("it is Testcontainers' all the same")
                .containsExactlyInAnyOrder(NAMED, SUPPORT);
    }

    @Test
    void aContainerOfTheSupportModulesOwnIsUnknownAtTheDependency() throws IOException {
        modules("support", "shop");
        module("support", testcontainers(""));
        module("shop", on("support", ""));
        shopTest(
                """
                package org.example.shop;
                import org.example.support.SupportContainer;
                class ShopTest { Object o = new SupportContainer("postgres:16"); }
                """);

        assertThat(containers())
                .as("whether it is Testcontainers' is not read")
                .containsExactlyInAnyOrder("container unknown shop/pom.xml:6", SUPPORT);
    }

    @Test
    void aModuleWhoseDependencyIsItsParentsIsNamedByItsOwnPom() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<modules><module>shop</module><module>other/support</module></modules>"
                                + on("support", "")));
        module("shop", "");
        f.pom(
                "other/support/pom.xml",
                project("support", testcontainers("")).replace("<packaging>pom</packaging>", ""));
        shopTest("import org.testcontainers.junit.jupiter.Testcontainers;\nclass ShopTest { }");

        assertThat(containers())
                .as("the parent's line would not say which module")
                .containsExactlyInAnyOrder(
                        "container unknown shop/pom.xml:0",
                        "container unknown other/support/pom.xml:7");
    }

    @Test
    void aManagedScopeHoldsAsTheWrittenOneDoes() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<modules><module>support</module><module>shop</module></modules>"
                                + "<dependencyManagement>"
                                + testcontainers("<scope>test</scope>")
                                + "</dependencyManagement>"));
        module("support", testcontainers("").replace("<version>1</version>", ""));
        module("shop", on("support", ""));
        shopTest(STARTS);

        assertThat(containers())
                .as("a test scope is not handed on, wherever it is set")
                .containsExactly(SUPPORT);
    }

    @Test
    void modulesThatDependOnEachOtherInACircleAreAnswered() throws IOException {
        modules("shop", "middle");
        module("shop", on("middle", ""));
        module("middle", on("shop", ""));
        shopTest(STARTS);

        assertThat(containers()).as("no Testcontainers in it, and an end").isEmpty();
    }

    private void modules(String... names) throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<modules><module>"
                                + String.join("</module><module>", names)
                                + "</module></modules>"));
    }

    private void module(String name, String body) throws IOException {
        f.pom(
                name + "/pom.xml",
                """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <parent><groupId>org.example</groupId><artifactId>child</artifactId>
                    <version>1</version></parent>
                  <artifactId>%s</artifactId>
                %s
                </project>
                """
                        .formatted(name, body));
    }

    private static String testcontainers(String how) {
        return dependency("org.testcontainers", "postgresql", how);
    }

    private static String on(String module, String how) {
        return dependency("${project.groupId}", module, how);
    }

    private static String dependency(String group, String artifact, String how) {
        return "<dependencies><dependency><groupId>%s</groupId><artifactId>%s</artifactId>"
                        .formatted(group, artifact)
                + "<version>1</version>"
                + how
                + "</dependency></dependencies>";
    }

    private void shopTest(String source) throws IOException {
        Path file = f.checkout.resolve("shop/src/test/java/ShopTest.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, source);
    }
}
