package com.bulkEmail.service;

import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.db.models.JobHistory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobHistoryService {
    private final MongoTemplate mongo;

    public void record(String jobId, String event, JobStatus from, JobStatus to, String actor, Map<String, ?> details) {
        log.debug("Job history job={} event={} {} -> {} actor={}", jobId, event, from, to, actor);
        mongo.insert(JobHistory.builder().jobId(jobId).event(event).fromStatus(from).toStatus(to)
                .actor(actor).details(details == null ? Map.of() : Map.copyOf(details)).timestamp(Instant.now()).build());
    }

    public List<JobHistory> forJob(String jobId) {
        return mongo.find(Query.query(Criteria.where("jobId").is(jobId)).with(Sort.by("timestamp")).limit(1000), JobHistory.class);
    }
}
