package com.bulkEmail.middleWare.utility.emailProviders.impl;

import com.bulkEmail.common.exceptions.EmailSendException;
import com.bulkEmail.middleWare.utility.emailProviders.EmailProvider;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.web.dto.SendResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Dev/test provider: logs instead of sending. Addresses containing "+fail" fail transiently, "+reject" permanently. */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "log")
public class LoggingEmailProvider implements EmailProvider {
    @Override
    public String name() {
        return "LOG";
    }

    @Override
    public SendResult send(EmailMessage m) {
        log.debug("[LOG-PROVIDER] simulating send to={} idempotencyKey={}", m.to(), m.idempotencyKey());
        if (m.to().contains("+reject")) {
            log.debug("[LOG-PROVIDER] simulating permanent rejection for {}", m.to());
            throw new EmailSendException("Simulated permanent rejection", true, "SIMULATED_REJECT", null);
        }
        if (m.to().contains("+fail")) {
            log.debug("[LOG-PROVIDER] simulating transient failure for {}", m.to());
            throw new EmailSendException("Simulated transient failure", false, "SIMULATED_TRANSIENT", null);
        }
        log.info("[LOG-PROVIDER] to={} subject={} attachments={} key={}", m.to(), m.subject(),
                m.attachments() == null ? 0 : m.attachments().size(), m.idempotencyKey());
        return new SendResult("log-" + UUID.randomUUID());
    }
}
