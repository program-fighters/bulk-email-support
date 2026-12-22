package com.bulkEmail.job;

import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.middleWare.RetryPolicy;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.db.models.EmailJob;
import com.bulkEmail.web.dto.JobCounters;
import com.bulkEmail.web.dto.JobDtos;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RetryPolicyAndProgressTest {
    @Test
    void exponentialBackoffSchedule() {
        var props = new AppProperties(null, null, null, null,
                new AppProperties.Retry(5, List.of(Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofMinutes(30))),
                null, null, null, null, null);
        RetryPolicy p = new RetryPolicy(props);
        assertThat(p.delayFor(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(p.delayFor(2)).isEqualTo(Duration.ofMinutes(2));
        assertThat(p.delayFor(9)).isEqualTo(Duration.ofMinutes(30));
        assertThat(p.canRetry(4)).isTrue();
        assertThat(p.canRetry(5)).isFalse();
    }

    @Test
    void progressFromCounters() {
        EmailJob j = EmailJob.builder().id("J").status(JobStatus.PROCESSING).materialized(true)
                .counters(new JobCounters(10000, 2000, 0, 500, 7200, 300, 0, 0)).build();
        var p = JobDtos.JobProgress.from(j);
        assertThat(p.progressPercentage()).isEqualTo(75);
        assertThat(p.totalRecipients()).isEqualTo(10000);
        assertThat(p.sent()).isEqualTo(7200);
    }
}