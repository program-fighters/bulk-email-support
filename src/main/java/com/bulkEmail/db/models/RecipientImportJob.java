package com.bulkEmail.db.models;

import com.bulkEmail.common.enums.DuplicatePolicy;
import com.bulkEmail.common.enums.ImportStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("recipient_import_jobs")
public class RecipientImportJob {
    @Id
    private String id;
    @Indexed
    private String groupId;
    private String ownerId;
    private String originalFilename;
    private String fileType;
    /** GridFS id of the uploaded file - lets an interrupted import be re-processed after restart. */
    private String storageId;
    private Map<String, String> columnMapping;
    private DuplicatePolicy duplicatePolicy;
    @Indexed
    private ImportStatus status;
    private long totalRows;
    private long importedRows;
    private long updatedRows;
    private long duplicateRows;
    private long invalidRows;
    /** GridFS id of the generated CSV error report. */
    private String errorReportId;
    private String failureReason;
    private String lockedBy;
    private Instant lockedUntil;
    private Instant createdAt;
    private Instant startedAt;
    private Instant completedAt;
}
