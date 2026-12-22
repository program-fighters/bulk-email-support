package com.bulkEmail.middleWare.utility.emailProviders.impl;

import com.bulkEmail.middleWare.utility.emailProviders.EmailProvider;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.web.dto.SendResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * AWS SES adapter using the SES SMTP interface (configure spring.mail.host=email-smtp.<region>.amazonaws.com
 * with SES SMTP credentials). Avoids pulling the full AWS SDK; swap to SesV2Client if SDK features are needed.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "ses")
public class SesEmailProvider implements EmailProvider {
    private final SmtpEmailProvider delegate;

    public SesEmailProvider(JavaMailSender sender, com.bulkEmail.config.AppProperties props) {
        this.delegate = new SmtpEmailProvider(sender, props);
        log.debug("SES provider initialised (delegating to SMTP interface)");
    }

    @Override
    public String name() {
        return "SES";
    }

    @Override
    public SendResult send(EmailMessage message) {
        log.debug("SES send to={} idempotencyKey={}", message.to(), message.idempotencyKey());
        return delegate.send(message);
    }
}
