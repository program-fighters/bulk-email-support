package com.bulkEmail.template;

import com.bulkEmail.common.enums.TemplateType;
import com.bulkEmail.middleWare.PlaceholderEngine;
import com.bulkEmail.middleWare.TemplateRenderer;
import com.bulkEmail.web.dto.TemplateSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TemplateRendererTest {
    private final TemplateRenderer renderer = new TemplateRenderer(new PlaceholderEngine());

    @Test
    void htmlCombinesHeaderBodyFooter() {
        var s = new TemplateSnapshot("t", "C", 1, TemplateType.HTML, "Hi {{n}}", "<p>{{n}}</p>", null,
                "h", 1, "<header>H</header>", "f", 1, "<footer>F {{n}}</footer>", Set.of("n"), List.of());
        var r = renderer.render(s, Map.of("n", "Ann"));
        assertThat(r.subject()).isEqualTo("Hi Ann");
        assertThat(r.html()).contains("<header>H</header><p>Ann</p><footer>F Ann</footer>");
    }

    @Test
    void plainTextHasNoHeaderFooter() {
        var s = new TemplateSnapshot("t", "C", 1, TemplateType.PLAIN_TEXT, "S", null, "Dear {{n}}",
                null, null, null, null, null, null, Set.of("n"), List.of());
        var r = renderer.render(s, Map.of("n", "Bob"));
        assertThat(r.html()).isNull();
        assertThat(r.text()).isEqualTo("Dear Bob");
    }
}