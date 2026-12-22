package com.bulkEmail.middleWare;

import com.bulkEmail.common.enums.TemplateType;
import com.bulkEmail.web.dto.TemplateDtos.RenderedPreview;
import com.bulkEmail.web.dto.TemplateSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/** Builds final email content from a snapshot: Header + Body + Footer for HTML; body only for PLAIN_TEXT. */
@Slf4j
@Component
@RequiredArgsConstructor
public class TemplateRenderer {
    private final PlaceholderEngine engine;

    public RenderedPreview render(TemplateSnapshot s, Map<String, String> data) {
        log.debug("Rendering template={} v{} type={} header={} footer={} dataKeys={}", s.templateCode(), s.templateVersion(),
                s.type(), s.headerId(), s.footerId(), data.keySet());
        Map<String, String> values = new HashMap<>(data);
        String subject = engine.renderSubject(s.subject(), values);
        if (s.type() == TemplateType.HTML) {
            String html = "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"></head><body>"
                    + nz(engine.render(s.headerHtml(), values, true))
                    + engine.render(s.htmlBody(), values, true)
                    + nz(engine.render(s.footerHtml(), values, true))
                    + "</body></html>";
            String text = s.plainTextBody() != null ? engine.render(s.plainTextBody(), values, false) : null;
            log.debug("Rendered HTML template={} subject='{}' htmlLength={} hasText={}", s.templateCode(), subject, html.length(), text != null);
            return new RenderedPreview(subject, html, text, s.attachments());
        }
        String text = engine.render(s.plainTextBody(), values, false);
        log.debug("Rendered PLAIN_TEXT template={} subject='{}' textLength={}", s.templateCode(), subject, text == null ? 0 : text.length());
        return new RenderedPreview(subject, null, text, s.attachments());
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
