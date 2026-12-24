package org.fuin.porelo.ecosystem.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Harm prevented: a value is read wrong or named at the wrong line, or a broken file ends the
 * adapter without an answer.
 */
class JsonNodeTest {
    @Test
    void eachValueIsReadWithItsLine() throws IOException {
        JsonNode file =
                JsonNode.parse(
                        """
                        {
                          "name": "a\\u0041\\n\\/\\"b",
                          "engines": {"node": ">=22"},
                          "files": [
                            "x",
                            true, null, -1.5e3
                          ]
                        }
                        """);

        assertThat(file.at("name").orElseThrow().text()).as("escapes").contains("aA\n/\"b");
        assertThat(file.at("engines", "node").orElseThrow().text()).as("a path").contains(">=22");
        assertThat(file.at("engines", "node").orElseThrow().line()).as("its line").isEqualTo(3);
        assertThat(file.at("files").orElseThrow().items())
                .as("each item's line")
                .extracting(JsonNode::line)
                .containsExactly(5, 6, 6, 6);
        assertThat(file.at("files").orElseThrow().items().get(1).isTrue()).as("a word").isTrue();
        assertThat(file.at("engines", "npm")).as("what is not there").isEmpty();
        assertThat(file.at("name", "node")).as("below a text").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{",
                "[1,]",
                "{\"a\" 1}",
                "{a: 1}",
                "\"a",
                "\"\\x\"",
                "\"\\u12\"",
                "tru",
                "1 2",
                "- 1",
                "01",
                "+1",
                ".5",
                "1.",
                "1e"
            })
    void whatIsNoJsonIsRefusedAndNeverCrashes(String text) {
        assertThatThrownBy(() -> JsonNode.parse(text))
                .as("'%s'", text)
                .isInstanceOf(IOException.class);
    }

    @Test
    void aTextNestedWithoutEndIsRefusedBeforeTheStackEnds() {
        assertThatThrownBy(() -> JsonNode.parse("[".repeat(1_000_000)))
                .as("a million open arrays")
                .isInstanceOf(IOException.class);
    }

    @Test
    void ofANameWrittenTwiceTheLastCountsOnlyWhereThatIsNoQuestion() throws IOException {
        String twice = "{\"a\": 1, \"a\": \"x\"}";

        assertThat(JsonNode.parse(twice).at("a").orElseThrow().text())
                .as("as npm reads its file")
                .contains("x");
        assertThatThrownBy(() -> JsonNode.parseUnambiguous(twice))
                .as("a vendor's answer")
                .isInstanceOf(IOException.class);
    }

    @Test
    void whatStandsThereIsNeverInTheRefusal() {
        assertThatThrownBy(() -> JsonNode.parse("{\n\"token\": s3cret}"))
                .as("a file may hold a secret")
                .hasMessage("no JSON from line 2 on");
    }
}
