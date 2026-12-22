package com.bulkEmail.db.models;

import com.bulkEmail.common.enums.JobStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("email_job_history")
@CompoundIndex(name = "job_ts", def = "{'jobId': 1, 'timestamp': 1}")
public class JobHistory {
    @Id
    private String id;
    private String jobId;
    private String event;
    private JobStatus fromStatus;
    private JobStatus toStatus;
    private String actor;
    private Map<String, Object> details;
    private Instant timestamp;
}
