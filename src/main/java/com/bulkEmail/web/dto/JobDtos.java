package com.bulkEmail.web.dto;

import com.bulkEmail.common.enums.ExecutionMode;
import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.db.models.EmailJob;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class JobDtos {
    private JobDtos() {
    }

    public record CreateJobRequest(
            @Size(max = 150) String jobName,
            @NotBlank String templateId,
            @NotEmpty @Size(max = 20) List<@NotBlank String> groupIds,
            @Size(max = 1000) String description,
            ExecutionMode executionMode,
            Instant scheduledAt,
            @Size(max = 50) Map<String, @Size(max = 5000) String> executionData,
            Boolean allowMissingData) {

        @AssertTrue(message = "scheduledAt is required (and must be in the future) for SCHEDULED execution")
        public boolean isScheduleValid() {
            return executionMode != ExecutionMode.SCHEDULED || (scheduledAt != null && scheduledAt.isAfter(Instant.now()));
        }
    }

    public record JobProgress(String jobId, JobStatus status, long totalRecipients, long pending, long queued, long processing,
                              long sent, long failed, long retryPending, long cancelled, int progressPercentage,
                              boolean materialized, Instant startedAt, Instant completedAt, Instant lastProcessedAt) {
        public static JobProgress from(EmailJob j) {
            JobCounters c = j.getCounters();
            long done = c.getSent() + c.getFailed() + c.getCancelled();
            long denom = Math.max(j.isMaterialized() ? c.getTotal() : Math.max(j.getExpectedRecipients(), c.getTotal()), 1);
            int pct = (int) Math.min(100, (done * 100) / denom);
            return new JobProgress(j.getId(), j.getStatus(), j.isMaterialized() ? c.getTotal() : j.getExpectedRecipients(),
                    c.getPending(), c.getQueued(), c.getProcessing(), c.getSent(), c.getFailed(), c.getRetryPending(),
                    c.getCancelled(), pct, j.isMaterialized(), j.getStartedAt(), j.getCompletedAt(), j.getLastProcessedAt());
        }
    }

    public record JobSummary(String jobId, String jobName, String description, String ownerId, String templateId,
                             String templateCode, int templateVersion, List<String> groupIds, ExecutionMode executionMode,
                             Instant scheduledAt, JobStatus status, JobProgress progress, String failureReason,
                             Instant createdAt) {
        public static JobSummary from(EmailJob j) {
            return new JobSummary(j.getId(), j.getJobName(), j.getDescription(), j.getOwnerId(), j.getTemplateId(),
                    j.getTemplateSnapshot() == null ? null : j.getTemplateSnapshot().templateCode(), j.getTemplateVersion(),
                    j.getGroupIds(), j.getExecutionMode(), j.getScheduledAt(), j.getStatus(), JobProgress.from(j),
                    j.getFailureReason(), j.getCreatedAt());
        }
    }

    public record JobStatistics(String jobId, JobProgress progress, Map<String, Long> failuresByErrorCode,
                                long totalAttempts, Double avgSendMs, Double durationSeconds, Double throughputPerMinute) {
    }
}
