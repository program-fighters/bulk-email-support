package com.bulkEmail.web.controllers;

import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.common.enums.RecipientStatus;
import com.bulkEmail.db.models.DeliveryAttempt;
import com.bulkEmail.db.models.EmailJobRecipient;
import com.bulkEmail.db.models.JobHistory;
import com.bulkEmail.service.JobService;
import com.bulkEmail.web.dto.ApiResponse;
import com.bulkEmail.web.dto.PageResponse;
import com.bulkEmail.web.dto.JobDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Tag(name = "Email Jobs")
@RestController
@RequestMapping("/api/v1/email/jobs")
@RequiredArgsConstructor
public class JobController {
    private final JobService jobs;

    @Operation(summary = "Create a bulk email job (returns immediately; processing is asynchronous)")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<JobSummary> create(@Valid @RequestBody CreateJobRequest req) {
        return ApiResponse.ok("Job accepted", jobs.create(req));
    }

    @GetMapping
    public ApiResponse<PageResponse<JobSummary>> list(@RequestParam(required = false) String q,
                                                      @RequestParam(required = false) JobStatus status,
                                                      @RequestParam(required = false) String ownerId,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(jobs.search(q, status, ownerId, from, to,
                PageRequest.of(page, Math.min(size, 100), Sort.by(Sort.Direction.DESC, "createdAt"))));
    }

    @GetMapping("/{jobId}")
    public ApiResponse<JobSummary> get(@PathVariable String jobId) {
        return ApiResponse.ok(JobSummary.from(jobs.getOwned(jobId)));
    }

    @GetMapping("/{jobId}/progress")
    public ApiResponse<JobProgress> progress(@PathVariable String jobId) {
        return ApiResponse.ok(jobs.progress(jobId));
    }

    @GetMapping("/{jobId}/statistics")
    public ApiResponse<JobStatistics> statistics(@PathVariable String jobId) {
        return ApiResponse.ok(jobs.statistics(jobId));
    }

    @GetMapping("/{jobId}/history")
    public ApiResponse<List<JobHistory>> history(@PathVariable String jobId) {
        return ApiResponse.ok(jobs.history(jobId));
    }

    @PostMapping("/{jobId}/pause")
    public ApiResponse<JobSummary> pause(@PathVariable String jobId) {
        return ApiResponse.ok("Job paused", jobs.pause(jobId));
    }

    @PostMapping("/{jobId}/resume")
    public ApiResponse<JobSummary> resume(@PathVariable String jobId) {
        return ApiResponse.ok("Job resumed", jobs.resume(jobId));
    }

    @PostMapping("/{jobId}/cancel")
    public ApiResponse<JobSummary> cancel(@PathVariable String jobId) {
        return ApiResponse.ok("Job cancelled", jobs.cancel(jobId));
    }

    @PostMapping("/{jobId}/retry-failed")
    public ApiResponse<Map<String, Object>> retryFailed(@PathVariable String jobId,
                                                        @RequestParam(defaultValue = "false") boolean includePermanent) {
        return ApiResponse.ok("Retry scheduled", jobs.retryFailed(jobId, includePermanent));
    }

    @GetMapping("/{jobId}/recipients")
    public ApiResponse<PageResponse<EmailJobRecipient>> recipients(@PathVariable String jobId,
                                                                   @RequestParam(required = false) RecipientStatus status,
                                                                   @RequestParam(required = false) String q,
                                                                   @RequestParam(defaultValue = "0") int page,
                                                                   @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(jobs.recipients(jobId, status, q, PageRequest.of(page, Math.min(size, 200))));
    }

    @GetMapping("/{jobId}/recipients/failed")
    public ApiResponse<PageResponse<EmailJobRecipient>> failed(@PathVariable String jobId,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(jobs.recipients(jobId, RecipientStatus.FAILED, null, PageRequest.of(page, Math.min(size, 200))));
    }

    @GetMapping("/{jobId}/recipients/{recipientId}")
    public ApiResponse<EmailJobRecipient> recipient(@PathVariable String jobId, @PathVariable String recipientId) {
        return ApiResponse.ok(jobs.recipient(jobId, recipientId));
    }

    @GetMapping("/{jobId}/recipients/{recipientId}/attempts")
    public ApiResponse<List<DeliveryAttempt>> attempts(@PathVariable String jobId, @PathVariable String recipientId) {
        return ApiResponse.ok(jobs.attempts(jobId, recipientId));
    }
}
