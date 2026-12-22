package com.bulkEmail.template;

import com.bulkEmail.middleWare.PlaceholderEngine;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;

class PlaceholderEngineTest {
    private final PlaceholderEngine engine = new PlaceholderEngine();

    @Test
    void extractsPlaceholders() {
        assertThat(engine.extract("Hello {{userName}}", "ref {{ referenceNumber }} {{userName}}"))
                .containsExactly("userName", "referenceNumber");
    }

    @Test
    void rendersAndEscapesHtml() {
        String out = engine.render("<p>Dear {{name}}</p>", Map.of("name", "<script>x</script>"), true);
        assertThat(out).isEqualTo("<p>Dear &lt;script&gt;x&lt;/script&gt;</p>");
    }

    @Test
    void plainTextNotEscaped() {
        assertThat(engine.render("A {{v}}", Map.of("v", "<b>"), false)).isEqualTo("A <b>");
    }

    @Test
    void unresolvedPlaceholderFails() {
        assertThatThrownBy(() -> engine.render("Hi {{missing}}", Map.of(), false))
                .isInstanceOf(PlaceholderEngine.UnresolvedPlaceholderException.class);
    }

    @Test
    void noExpressionEvaluationAndRegexSafe() {
        assertThat(engine.render("{{v}}", Map.of("v", "$1 \\ ${x} {{other}}"), false)).isEqualTo("$1 \\ ${x} {{other}}");
    }

    @Test
    void detectsMalformedAndMissing() {
        assertThat(engine.malformed("{{1bad}} {{ok}} {{a-b}}")).containsExactlyInAnyOrder("{{1bad}}", "{{a-b}}");
        assertThat(engine.missing(Set.of("a", "b"), Map.of("a", "1"))).containsExactly("b");
    }

    @Test
    void subjectStripsNewlines() {
        assertThat(engine.renderSubject("Hi {{n}}", Map.of("n", "x\r\nBcc: evil@x.com"))).isEqualTo("Hi x Bcc: evil@x.com");
    }
}