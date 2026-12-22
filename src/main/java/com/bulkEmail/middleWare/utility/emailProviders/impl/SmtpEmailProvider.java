package com.bulkEmail.middleWare.utility.emailProviders.impl;

import com.bulkEmail.common.exceptions.EmailSendException;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.middleWare.utility.emailProviders.EmailProvider;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.web.dto.SendResult;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.io.UnsupportedEncodingException;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "smtp", matchIfMissing = true)
@RequiredArgsConstructor
public class SmtpEmailProvider implements EmailProvider {
    private final JavaMailSender mailSender;
    private final AppProperties props;

    @Override
    public String name() {
        return "SMTP";
    }

    @Override
    public SendResult send(EmailMessage m) {
        long start = System.nanoTime();
        try {
            MimeMessage mime = mailSender.createMimeMessage();
            boolean multipart = m.attachments() != null && !m.attachments().isEmpty() || (m.htmlBody() != null && m.textBody() != null);
            log.debug("SMTP building MIME message to={} multipart={} html={} text={} attachments={}", m.to(), multipart,
                    m.htmlBody() != null, m.textBody() != null, m.attachments() == null ? 0 : m.attachments().size());
            MimeMessageHelper helper = new MimeMessageHelper(mime, multipart, "UTF-8");
            helper.setFrom(props.email().fromAddress(), props.email().fromName());
            if (m.toName() != null && !m.toName().isBlank()) {
                helper.setTo(new jakarta.mail.internet.InternetAddress(m.to(), m.toName(), "UTF-8"));
            } else {
                helper.setTo(m.to());
            }
            helper.setSubject(m.subject());
            if (m.htmlBody() != null && m.textBody() != null) {
                helper.setText(m.textBody(), m.htmlBody());
            } else if (m.htmlBody() != null) {
                helper.setText(m.htmlBody(), true);
            } else {
                assert m.textBody() != null;
                helper.setText(m.textBody(), false);
            }
            if (m.attachments() != null) {
                for (var a : m.attachments()) {
                    log.debug("SMTP adding attachment name={} type={} size={} bytes", a.filename(), a.contentType(), a.content().length);
                    helper.addAttachment(a.filename(), new ByteArrayResource(a.content()), a.contentType());
                }
            }
            if (m.idempotencyKey() != null) {
                mime.setHeader("X-Idempotency-Key", m.idempotencyKey());
            }
            mime.saveChanges();
            String domain = props.email().fromAddress().substring(props.email().fromAddress().indexOf('@') + 1);
            mime.setHeader("Message-ID", "<" + m.idempotencyKey() + "@" + domain + ">");
            log.debug("SMTP sending from={} to={} subject='{}' messageId={}", props.email().fromAddress(), m.to(),
                    m.subject(), mime.getMessageID());
            mailSender.send(mime);
            log.debug("SMTP send OK to={} messageId={} in {} ms", m.to(), mime.getMessageID(), (System.nanoTime() - start) / 1_000_000);
            return new SendResult(mime.getMessageID());
        } catch (MailAuthenticationException e) {
            log.debug("SMTP authentication failed to={}: {}", m.to(), e.getMessage());
            throw new EmailSendException("SMTP authentication failed", false, "SMTP_AUTH", e);
        } catch (MailSendException e) {
            boolean permanent = e.getFailedMessages().values().stream().anyMatch(SmtpEmailProvider::isPermanent);
            log.debug("SMTP send failed to={} permanent={}: {}", m.to(), permanent, e.getMessage());
            throw new EmailSendException(e.getMessage(), permanent, permanent ? "SMTP_REJECTED" : "SMTP_TRANSIENT", e);
        } catch (MailException e) {
            log.debug("SMTP error to={}: {}", m.to(), e.getMessage(), e);
            throw new EmailSendException(e.getMessage(), false, "SMTP_ERROR", e);
        } catch (MessagingException | UnsupportedEncodingException e) {
            log.debug("SMTP invalid message to={}: {}", m.to(), e.getMessage());
            throw new EmailSendException("Invalid message: " + e.getMessage(), true, "INVALID_MESSAGE", e);
        }
    }

    private static boolean isPermanent(Exception e) {
        log.debug("SMTP classifying failure {}: {}", e.getClass().getSimpleName(), e.getMessage());
        if (e instanceof AuthenticationFailedException) return false;
        if (e instanceof SendFailedException sfe) {
            String msg = String.valueOf(sfe.getMessage());
            return msg.matches("(?s).*\\b5\\d\\d\\b.*") || (sfe.getInvalidAddresses() != null && sfe.getInvalidAddresses().length > 0);
        }
        return false;
    }
}
