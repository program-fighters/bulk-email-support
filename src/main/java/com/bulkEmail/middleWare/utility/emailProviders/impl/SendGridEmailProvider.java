package com.bulkEmail.middleWare.utility.emailProviders.impl;

import com.bulkEmail.config.AppProperties;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.web.dto.SendResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.*;

/** SendGrid v3 Mail Send API adapter. custom_args carries the idempotency key for webhook reconciliation. */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "sendgrid")
public class SendGridEmailProvider extends com.bulkEmail.middleWare.utility.emailProviders.impl.HttpApiEmailProvider {
    private final RestClient client;
    private final String apiKey;
    private final AppProperties props;

    public SendGridEmailProvider(@Value("${app.email.sendgrid.api-key}") String apiKey, AppProperties props) {
        this.client = client("https://api.sendgrid.com");
        this.apiKey = apiKey;
        this.props = props;
        log.debug("SendGrid provider initialised apiKeyConfigured={} from={}", apiKey != null && !apiKey.isBlank(), props.email().fromAddress());
    }

    @Override
    public String name() {
        return "SENDGRID";
    }

    @Override
    public SendResult send(EmailMessage m) {
        List<Map<String, String>> content = new ArrayList<>();
        if (m.textBody() != null) content.add(Map.of("type", "text/plain", "value", m.textBody()));
        if (m.htmlBody() != null) content.add(Map.of("type", "text/html", "value", m.htmlBody()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("personalizations", List.of(Map.of("to", List.of(Map.of("email", m.to())),
                "custom_args", Map.of("idempotency_key", m.idempotencyKey()))));
        body.put("from", Map.of("email", props.email().fromAddress(), "name", props.email().fromName()));
        body.put("subject", m.subject());
        body.put("content", content);
        if (m.attachments() != null && !m.attachments().isEmpty()) {
            body.put("attachments", m.attachments().stream().map(a -> Map.of(
                    "content", Base64.getEncoder().encodeToString(a.content()),
                    "filename", a.filename(), "type", a.contentType())).toList());
        }
        log.debug("SendGrid request to={} subject='{}' contentParts={} attachments={} idempotencyKey={}", m.to(), m.subject(),
                content.size(), m.attachments() == null ? 0 : m.attachments().size(), m.idempotencyKey());
        return call(() -> client.post().uri("/v3/mail/send")
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity()
                .getHeaders().getFirst("X-Message-Id"));
    }
}
