package com.bulkEmail.messaging;

import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.common.enums.RecipientStatus;
import com.bulkEmail.common.enums.TemplateType;
import com.bulkEmail.middleWare.PlaceholderEngine;
import com.bulkEmail.middleWare.RetryPolicy;
import com.bulkEmail.middleWare.TemplateRenderer;
import com.bulkEmail.service.AttachmentService;
import com.bulkEmail.service.AuditService;
import com.bulkEmail.common.exceptions.EmailSendException;
import com.bulkEmail.web.dto.SendResult;
import com.bulkEmail.middleWare.utility.emailProviders.impl.ThrottledEmailSender;
import com.bulkEmail.service.EmailDeliveryService;
import com.bulkEmail.service.JobCounterService;
import com.bulkEmail.db.models.EmailJob;
import com.bulkEmail.db.models.EmailJobRecipient;
import com.bulkEmail.web.dto.EmailSendEvent;
import com.bulkEmail.web.dto.TemplateSnapshot;
import com.mongodb.client.result.UpdateResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Verifies idempotent claim semantics and retry/permanent failure classification without infrastructure. */
class EmailDeliveryServiceTest {
    MongoTemplate mongo = mock(MongoTemplate.class);
    JobCounterService counters = mock(JobCounterService.class);
    AttachmentService attachments = mock(AttachmentService.class);
    ThrottledEmailSender sender = mock(ThrottledEmailSender.class);
    RetryPolicy retry = mock(RetryPolicy.class);
    EmailDeliveryService service;
    EmailJob job;

    @BeforeEach
    void setUp() {
        service = new EmailDeliveryService(mongo, counters, new TemplateRenderer(new PlaceholderEngine()), attachments, sender, retry,
                mock(AuditService.class), new SimpleMeterRegistry());
        var snap = new TemplateSnapshot("t", "C", 1, TemplateType.PLAIN_TEXT, "Hi {{name}}", null, "Body {{name}}",
                null, null, null, null, null, null, Set.of("name"), List.of());
        job = EmailJob.builder().id("J1").status(JobStatus.PROCESSING).templateSnapshot(snap).build();
        when(mongo.findById("J1", EmailJob.class)).thenReturn(job);
        when(attachments.loadForSending(any())).thenReturn(List.of());
        when(sender.providerName()).thenReturn("test");
        when(mongo.updateFirst(any(Query.class), any(Update.class), eq(EmailJobRecipient.class))).thenReturn(UpdateResult.acknowledged(1, 1L, null));
    }

    private EmailJobRecipient claimed() {
        return EmailJobRecipient.builder().id("R1").jobId("J1").email("a@x.com").attempts(1).attemptBase(0)
                .executionId("E").idempotencyKey("J1-R1").attributes(Map.of("name", "Ann")).status(RecipientStatus.PROCESSING).build();
    }

    @Test
    void duplicateOrStaleMessageDoesNotSend() {
        when(mongo.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(EmailJobRecipient.class))).thenReturn(null);
        service.process(new EmailSendEvent("ev", "J1", "R1", 0));
        verify(sender, never()).send(any());
    }

    @Test
    void pausedJobDoesNotClaim() {
        job.setStatus(JobStatus.PAUSED);
        service.process(new EmailSendEvent("ev", "J1", "R1", 0));
        verify(mongo, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(EmailJobRecipient.class));
        verify(sender, never()).send(any());
    }

    @Test
    void successMarksSent() {
        when(mongo.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(EmailJobRecipient.class))).thenReturn(claimed());
        when(sender.send(any())).thenReturn(new SendResult("msg-1"));
        service.process(new EmailSendEvent("ev", "J1", "R1", 0));
        verify(sender).send(argThat(m -> m.idempotencyKey().equals("J1-R1") && m.subject().equals("Hi Ann")));
        verify(counters).transition("J1", RecipientStatus.PROCESSING, RecipientStatus.SENT, 1);
    }

    @Test
    void transientFailureSchedulesRetry() {
        when(mongo.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(EmailJobRecipient.class))).thenReturn(claimed());
        when(sender.send(any())).thenThrow(new EmailSendException("timeout", false, "SMTP_TIMEOUT", null));
        when(retry.canRetry(anyInt())).thenReturn(true);
        when(retry.delayFor(anyInt())).thenReturn(java.time.Duration.ofSeconds(30));
        service.process(new EmailSendEvent("ev", "J1", "R1", 0));
        verify(counters).transition("J1", RecipientStatus.PROCESSING, RecipientStatus.RETRY_PENDING, 1);
    }

    @Test
    void permanentFailureNotRetried() {
        when(mongo.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(EmailJobRecipient.class))).thenReturn(claimed());
        when(sender.send(any())).thenThrow(new EmailSendException("550 no such user", true, "REJECTED", null));
        when(retry.canRetry(anyInt())).thenReturn(true);
        service.process(new EmailSendEvent("ev", "J1", "R1", 0));
        verify(counters).transition("J1", RecipientStatus.PROCESSING, RecipientStatus.FAILED, 1);
    }
}