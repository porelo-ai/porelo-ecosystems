package org.fuin.porelo.ecosystem.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.ecosystem.maven.Fixture.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Harm prevented: a build's container is refused in a task, since nobody told the person its image,
 * or the person is asked to allow an image no build starts.
 */
class ContainerImagesTest extends DetectionCase {
    private static final String TESTCONTAINERS =
            """
            <dependencies><dependency>
              <groupId>org.testcontainers</groupId><artifactId>postgresql</artifactId>
              <version>1.20.0</version><scope>test</scope>
            </dependency></dependencies>
            """;
    private static final String IMPORTS = "import org.testcontainers.containers.*;\n";

    @Test
    void anImageIsNamedAtThePomAndAtTheConstantTheTestsStartItFrom() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        TESTCONTAINERS
                                + docker(
                                        """
                                        <image><alias>db</alias>
                                          <name>postgres:16</name><run/></image>
                                        """)));
        test(
                "src/test/java/a/PostgresTest.java",
                """
                package a;
                import org.testcontainers.postgresql.PostgreSQLContainer;
                import org.testcontainers.utility.DockerImageName;
                class PostgresTest {
                   private static final DockerImageName IMAGE = DockerImageName.parse("postgres:16");
                   private PostgreSQLContainer postgres;
                   void a() { postgres = new PostgreSQLContainer(IMAGE).withInitScript("x.sql"); }
                   void b() { postgres = new PostgreSQLContainer(IMAGE); }
                }
                """);

        assertThat(containers())
                .as("each place once, however often the constant is used")
                .containsExactlyInAnyOrder(
                        "container.postgres:16=postgres:16 pom.xml:14",
                        "container.postgres:16=postgres:16 src/test/java/a/PostgresTest.java:5");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "new GenericContainer<>(\"redis:7\")",
                "new GenericContainer(\"redis:7\").withExposedPorts(6379)",
                "new org.testcontainers.containers.GenericContainer<>(\"redis:7\")",
                "new RedisContainer<Map<String, List<A>>>(\"redis:7\", 1)",
                "new GenericContainer<>(\"redis:7\") { }",
                "new GenericContainer<>(DockerImageName.parse(\"redis:7\"))",
                "DockerImageName.parse(\"redis:7\")",
                "DockerImageName.parse(\"redis:7\").asCompatibleSubstituteFor(\"other:1\")",
                "DockerImageName.parse(\"redis:7\")"
                        + ".asCompatibleSubstituteFor(DockerImageName.parse(\"other:1\"))",
                "new GenericContainer<>(/* \"other:1\" */ \"redis:7\") // new XContainer(\"o:1\")",
                "new GenericContainer<>(TEXT)",
                "new GenericContainer<>(ATest.TEXT)",
                "new GenericContainer<>(this.TEXT)",
                "new GenericContainer<>("
                        + "org.testcontainers.utility.DockerImageName.parse(\"redis:7\"))",
                "DockerImageName.parse(TEXT)",
                "'\"' + '\\'' + new GenericContainer<>(\"redis:7\")",
                "new GenericContainer<>(\"red\\151s:7\")"
            })
    void anImageWrittenInTheSourceIsNamed(String expression) throws IOException {
        f.pom("pom.xml", project("child", TESTCONTAINERS));
        String constant = expression.contains("TEXT") ? "\"redis:7\"" : "\"unused:1\"";
        test(
                "src/test/java/ATest.java",
                IMPORTS
                        + "class ATest {\n"
                        + "Object o = "
                        + expression
                        + "\n;\n"
                        + "@Deprecated public static final String FIRST = \"first:1\", TEXT =\n"
                        + constant
                        + ";\n}\n");

        assertThat(containers())
                .as("where the literal stands")
                .containsExactly(
                        "container.redis:7=redis:7 src/test/java/ATest.java:"
                                + (expression.contains("TEXT") ? 6 : 3));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "new GenericContainer<>(\"redis:\" + VERSION)",
                "new GenericContainer<>(image())",
                "new GenericContainer<>(Images.REDIS)",
                "new GenericContainer<>(REDIS)",
                "new GenericContainer<>(NOT_FINAL)",
                "new PostgreSQLContainer<>()",
                "new GenericContainer<>(new ImageFromDockerfile())",
                "new ComposeContainer(new File(\"compose.yml\"))",
                "new DockerComposeContainer<>(\"app:1\", new File(\"compose.yml\"))",
                "new KafkaContainer(\"5.4.3\")",
                "new GenericContainer<>(\"%s:7\")",
                "new GenericContainer<>(\"\")",
                "DockerImageName.parse(\"redis\").withTag(\"7\")",
                "DockerImageName.parse(\"redis:7\")"
                        + ".asCompatibleSubstituteFor(\"other\").withTag(\"8\")",
                "new GenericContainer<>(DockerImageName.parse(\"redis\").withTag(\"7\"))",
                "DockerImageName.parse(HOST + \"/redis:7\")",
                "new GenericContainer<>(true ? \"redis:7\" : \"redis:8\")",
                "DockerImageName.parse(\"redis\"); Object p = o.withTag(\"7\")"
            })
    void anImageThatCannotBeReadIsUnknownAtItsLineAndNeverGuessed(String expression)
            throws IOException {
        f.pom("pom.xml", project("child", TESTCONTAINERS));
        test(
                "src/test/java/ATest.java",
                IMPORTS
                        + "class ATest {\nObject o = "
                        + expression
                        + ";\nstatic String NOT_FINAL = \"redis:7\";\n}\n");

        assertThat(containers())
                .as("once, though two rules see one expression")
                .containsExactly("container unknown src/test/java/ATest.java:3");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "// new GenericContainer<>(\"redis:7\")",
                "/* new GenericContainer<>(\"redis:7\")\n */",
                "String s = \"new GenericContainer<>(\\\"redis:7\\\")\";",
                "String s = \"\"\"\n new GenericContainer<>(\"redis:7\") \\\"\"\"\n\"\"\";",
                "GenericContainer<?> field;",
                "void a(GenericContainer<?> c) { c.start(); }",
                "Object o = new KafkaMessageListenerContainer<>(\"topic:1\");"
            })
    void whatOnlyLooksLikeAContainerNamesNoImage(String source) throws IOException {
        f.pom("pom.xml", project("child", TESTCONTAINERS));
        test(
                "src/test/java/ATest.java",
                "import org.springframework.kafka.listener.KafkaMessageListenerContainer;\n"
                        + IMPORTS
                        + "class ATest {\n"
                        + source
                        + "\n}\n");

        assertThat(containers())
                .as("only the dependency says that containers are started")
                .containsExactly("container unknown pom.xml:7");
    }

    @Test
    void aClassWithoutTheImportNamesNoImage() throws IOException {
        f.pom("pom.xml", project("child", TESTCONTAINERS));
        test("src/test/java/A.java", "class A { Object o = new ShippingContainer(\"box:1\"); }");

        assertThat(containers())
                .as("its container is another one")
                .containsExactly("container unknown pom.xml:7");
    }

    @Test
    void aSourceOfAModuleWithoutTestcontainersIsNotRead() throws IOException {
        f.pom("pom.xml", project("child", ""));
        test("src/test/java/A.java", IMPORTS + "class A { Object o = new AContainer(\"a:1\"); }");

        assertThat(containers()).as("it does not compile there").isEmpty();
    }

    @Test
    void theModulesOwnTestFolderIsRead() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<build><testSourceDirectory>t</testSourceDirectory></build>"
                                + TESTCONTAINERS));
        test("t/A.java", IMPORTS + "class A { Object o = new AContainer(\"a:1\"); }");

        assertThat(containers())
                .as("as the pom sets it")
                .containsExactly("container.a:1=a:1 t/A.java:2");
    }

    @Test
    void aParentThatHandsTheDependencyDownIsNotUnknownBesideAModuleThatWasRead()
            throws IOException {
        f.pom(
                "pom.xml",
                project("child", "<modules><module>m</module></modules>" + TESTCONTAINERS));
        f.pom("m/pom.xml", module(""));
        test("m/src/test/java/A.java", IMPORTS + "class A { Object o = new AContainer(\"a:1\"); }");

        assertThat(containers())
                .as("the module's image answers for the dependency they share")
                .containsExactly("container.a:1=a:1 m/src/test/java/A.java:2");
    }

    @Test
    void aModuleWithADependencyOfItsOwnIsUnknownBesideOneThatWasRead() throws IOException {
        f.pom(
                "pom.xml",
                project("child", "<modules><module>m</module></modules>" + TESTCONTAINERS));
        f.pom("m/pom.xml", module(TESTCONTAINERS));
        test("src/test/java/A.java", IMPORTS + "class A { Object o = new AContainer(\"a:1\"); }");

        assertThat(containers())
                .as("what it starts was not found, whatever its parent names")
                .containsExactlyInAnyOrder(
                        "container.a:1=a:1 src/test/java/A.java:2",
                        "container unknown m/pom.xml:6");
    }

    @Test
    void aFileTooLargeToReadIsSaid() throws IOException {
        f.pom("pom.xml", project("child", TESTCONTAINERS));
        test("src/test/java/A.java", IMPORTS + " ".repeat(1024 * 1024));

        assertThat(detect().unplaced())
                .as("an image in it would be missing without a word")
                .anySatisfy(
                        u -> {
                            assertThat(u.file()).as("which").isEqualTo("src/test/java/A.java");
                            assertThat(u.note()).as("why").contains("too large");
                        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"redis:7",
                "\"\"\" redis:7",
                "/* redis",
                "'",
                "\"\\",
                "new GenericContainer<>(",
                "new GenericContainer<",
                "DockerImageName.parse(",
                "static final String A =",
                "new"
            })
    void aBrokenSourceIsAnsweredToo(String source) throws IOException {
        f.pom("pom.xml", project("child", TESTCONTAINERS));
        test("src/test/java/A.java", IMPORTS + source);

        assertThat(containers()).as("an answer, not a crash").hasSize(1);
    }

    @Test
    void anImageThePluginBuildsItselfIsNoneToPull() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        docker(
                                """
                                <image><name>my/app:1</name><build><from>a:1</from></build></image>
                                """)));

        assertThat(containers()).as("nobody can pull it").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<image>\n<name>postgres:${nowhere}</name></image>",
                "<image>\n<run/></image>",
                "<image><name>\napp:%v</name></image>",
                "<image><name>a:1</name><registry>mirror.example</registry></image>",
                "<image><name>a:1</name></image></images><pullRegistry>m.example</pullRegistry><images>",
                "<image>\n<name>a:1</name><external><type>compose</type></external></image>"
            })
    void anImageThePomDoesNotSpellOutIsUnknown(String image) throws IOException {
        f.pom("pom.xml", project("child", docker(image)));

        assertThat(containers())
                .as("never guessed")
                .singleElement()
                .asString()
                .startsWith("container unknown pom.xml:");
    }

    @Test
    void aPropertyInAnImagesNameIsFilledIn() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<properties><pg>16</pg></properties>"
                                + docker("<image><name>postgres:${pg}</name></image>")));

        assertThat(containers())
                .as("as Maven fills it in")
                .singleElement()
                .asString()
                .startsWith("container.postgres:16=postgres:16 pom.xml:");
    }

    @Test
    void anImageAModuleReplacesIsNotNamed() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<modules><module>m</module></modules><build><pluginManagement><plugins>"
                                + dockerPlugin("<image><name>old:1</name></image>")
                                + "</plugins></pluginManagement></build>"));
        f.pom(
                "m/pom.xml",
                module(
                        "<build><plugins>"
                                + dockerPlugin("<image><name>new:1</name></image>")
                                + "</plugins></build>"));

        assertThat(detect().findings().stream().map(Finding::key))
                .as("only what the plugin runs with")
                .contains("container.new:1")
                .doesNotContain("container.old:1");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "<images><image><name>a:1</name></image></images> | container.a:1=a:1 pom.xml:",
                "<pullRegistry>m.example</pullRegistry><images><image><name>a:1</name></image>"
                        + "</images> | container unknown pom.xml:",
                "<skip>true</skip><images><image><name>a:1</name></image></images> | "
            })
    void whatTheManagementSetsHoldsForTheModuleThatUsesThePlugin(
            String configuration, String expected) throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<build><pluginManagement><plugins>"
                                + dockerPlugin("").replace("<images></images>", configuration)
                                + "</plugins></pluginManagement><plugins>"
                                + dockerPlugin("").replaceAll("(?s)<configuration>.*\\n", "")
                                + "</plugin></plugins></build>"));

        assertThat(containers())
                .as("Maven lays the module's plugin over it")
                .hasSize(expected == null ? 0 : 1)
                .allMatch(c -> c.startsWith(String.valueOf(expected)));
    }

    @Test
    void twoConstantsOfOneNameInAFileAreNotTakenForEachOther() throws IOException {
        f.pom("pom.xml", project("child", TESTCONTAINERS));
        test(
                "src/test/java/ATest.java",
                IMPORTS
                        + """
                        class ATest {
                          class A { static final String I = "a:1"; Object o = new XContainer(I); }
                          class B { static final String I = "b:1"; Object o = new XContainer(I); }
                        }
                        """);

        assertThat(containers())
                .as("which one is meant is not read")
                .containsExactly(
                        "container unknown src/test/java/ATest.java:3",
                        "container unknown src/test/java/ATest.java:4");
    }

    @Test
    void anImageOfAnExecutionIsNamed() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        plugin(
                                "io.fabric8",
                                "docker-maven-plugin",
                                """
                                <executions><execution><id>start</id><configuration><images>
                                  <image><name>a:1</name></image>
                                </images></configuration></execution></executions>
                                """)));

        assertThat(containers())
                .as("the goal starts it")
                .singleElement()
                .asString()
                .startsWith("container.a:1=a:1 pom.xml:");
    }

    @Test
    void anExecutionThatLeavesTheNameToThePluginAddsNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        docker("<image><alias>db</alias><name>a:1</name></image>")
                                .replace(
                                        "</plugin>",
                                        """
                                        <executions><execution><id>start</id>
                                          <configuration><images><image><alias>db</alias><run/>
                                          </image></images></configuration>
                                        </execution></executions></plugin>
                                        """)));

        assertThat(containers())
                .as("Maven lays it over the plugin's own")
                .singleElement()
                .asString()
                .startsWith("container.a:1=a:1 pom.xml:");
    }

    @Test
    void aSkippedPluginStartsNothing() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        docker("<image><name>a:1</name></image>")
                                .replace("<images>", "<skip>true</skip><images>")));

        assertThat(containers()).as("no build pulls it").isEmpty();
        assertThat(detect().unplaced()).as("and nothing is warned of").isEmpty();
    }

    @Test
    void aParentsPluginWithoutImagesIsNotUnknownBesideAModuleThatNamesThem() throws IOException {
        String bare = "<build><plugins>" + dockerPlugin("").replaceAll("<configuration>.*\n", "");
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<modules><module>m</module></modules>" + bare + "</plugins></build>"));
        f.pom("m/pom.xml", module(docker("<image><name>a:1</name></image>")));

        assertThat(containers())
                .as("a plugin with no image starts nothing, and the module's is named")
                .singleElement()
                .asString()
                .startsWith("container.a:1=a:1 m/pom.xml:");
    }

    @Test
    void aModuleWhoseTestsNameNoImageIsUnknownBesideOneThatWasRead() throws IOException {
        f.pom(
                "pom.xml",
                project(
                        "child",
                        "<modules><module>m</module><module>n</module></modules>"
                                + TESTCONTAINERS));
        f.pom("m/pom.xml", module(""));
        f.pom("n/pom.xml", module("").replace("<artifactId>m<", "<artifactId>n<"));
        test("m/src/test/java/A.java", IMPORTS + "class A { Object o = new AContainer(\"a:1\"); }");
        test("n/src/test/java/B.java", "class B { }");

        assertThat(containers())
                .as("its containers may start from elsewhere")
                .containsExactlyInAnyOrder(
                        "container.a:1=a:1 m/src/test/java/A.java:2",
                        "container unknown pom.xml:7");
    }

    private List<String> containers() {
        return detect().findings().stream()
                .filter(x -> x.key().equals("container") || x.key().startsWith("container."))
                .peek(
                        x ->
                                assertThat(x.part())
                                        .as("where Porelo looks for it")
                                        .isEqualTo(Finding.Part.TOOLS))
                .map(
                        x ->
                                x.key()
                                        + (x.unknown() ? " unknown" : "=" + x.value())
                                        + " "
                                        + x.file()
                                        + ":"
                                        + x.line())
                .toList();
    }

    private void test(String relative, String source) throws IOException {
        Path file = f.checkout.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, source);
    }

    private static String docker(String images) {
        return "<build><plugins>" + dockerPlugin(images) + "</plugins></build>";
    }

    private static String dockerPlugin(String images) {
        return """
                <plugin>
                  <groupId>io.fabric8</groupId><artifactId>docker-maven-plugin</artifactId>
                  <configuration><images>%s</images></configuration>
                </plugin>
                """
                .formatted(images);
    }

    private static String module(String body) {
        return """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <parent><groupId>org.example</groupId><artifactId>child</artifactId>
                    <version>1</version></parent>
                  <artifactId>m</artifactId>
                %s
                </project>
                """
                .formatted(body);
    }
}
