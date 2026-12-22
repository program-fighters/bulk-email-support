package com.bulkEmail.service;

import com.bulkEmail.common.enums.DuplicatePolicy;
import com.bulkEmail.common.enums.ImportStatus;
import com.bulkEmail.common.enums.Role;
import com.bulkEmail.db.models.RecipientGroup;
import com.bulkEmail.db.models.RecipientImportJob;
import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.web.dto.GroupDtos.BulkResult;
import com.bulkEmail.web.dto.GroupDtos.RowError;
import com.bulkEmail.service.GroupService.ImportRow;
import com.github.pjfanning.xlsx.StreamingReader;
import com.mongodb.client.gridfs.model.GridFSFile;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import com.opencsv.CSVWriter;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.bson.types.ObjectId;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.gridfs.GridFsTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/**
 * Import flow:
 * 1. Upload persisted to GridFS + import job (UPLOADED) -> response returned immediately.
 * 2. Async worker leases the job (PROCESSING, lockedUntil) and streams rows in chunks.
 * 3. On crash the lease expires; the scheduler re-leases and re-processes from scratch. Re-processing is
 *    idempotent because of the unique (groupId,email) index (already-imported rows become "duplicates").
 */
@Slf4j
@Service
public class RecipientImportService {
    private static final String INSTANCE = UUID.randomUUID().toString();
    private static final int MAX_REPORTED_ERRORS = 100_000;

    private final MongoTemplate mongo;
    private final GridFsTemplate gridFs;
    private final GroupService groupService;
    private final AppProperties props;
    private final AuditService audit;
    private final TaskExecutor executor;

    public RecipientImportService(MongoTemplate mongo, GridFsTemplate gridFs, GroupService groupService, AppProperties props,
                                  AuditService audit, @Qualifier("appTaskExecutor") TaskExecutor executor) {
        this.mongo = mongo;
        this.gridFs = gridFs;
        this.groupService = groupService;
        this.props = props;
        this.audit = audit;
        this.executor = executor;
    }

    public RecipientImportJob upload(String groupId, MultipartFile file, Map<String, String> mapping, DuplicatePolicy policy) {
        log.debug("Import upload group={} file={} size={} mapping={} policy={}", groupId,
                file == null ? null : file.getOriginalFilename(), file == null ? 0 : file.getSize(), mapping, policy);
        RecipientGroup group = groupService.getOwned(groupId);
        if (file == null || file.isEmpty()) throw ApiException.badRequest("File is required");
        if (file.getSize() > props.imports().maxFileSizeBytes()) throw ApiException.badRequest("Import file too large");
        String name = Optional.ofNullable(file.getOriginalFilename()).orElse("upload").toLowerCase(Locale.ROOT);
        String type = name.endsWith(".csv") ? "CSV" : name.endsWith(".xlsx") ? "XLSX" : null;
        if (type == null) throw ApiException.badRequest("Only .csv and .xlsx files are supported");
        ObjectId fileId;
        try (InputStream in = new BufferedInputStream(file.getInputStream())) {
            in.mark(8);
            byte[] head = in.readNBytes(4);
            in.reset();
            boolean zip = head.length == 4 && head[0] == 'P' && head[1] == 'K';
            if ("XLSX".equals(type) != zip) throw ApiException.badRequest("File content does not match its extension");
            fileId = gridFs.store(in, "import-" + UUID.randomUUID() + "." + type.toLowerCase(), file.getContentType(),
                    new org.bson.Document("purpose", "recipient-import").append("groupId", groupId));
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read upload");
        }
        RecipientImportJob job = mongo.insert(RecipientImportJob.builder()
                .groupId(groupId).ownerId(group.getOwnerId())
                .originalFilename(file.getOriginalFilename()).fileType(type).storageId(fileId.toHexString())
                .columnMapping(mapping == null ? Map.of() : mapping)
                .duplicatePolicy(policy == null ? DuplicatePolicy.SKIP : policy)
                .status(ImportStatus.UPLOADED).createdAt(Instant.now()).build());
        audit.log("RECIPIENT_IMPORT_UPLOADED", "GROUP", groupId, Map.of("importId", job.getId(), "file", String.valueOf(file.getOriginalFilename())));
        String jobId = job.getId();
        log.debug("Import job created id={} type={} storageId={}; scheduling async processing", jobId, type, fileId);
        executor.execute(() -> tryProcess(jobId));
        return job;
    }

    public RecipientImportJob get(String groupId, String importId) {
        groupService.getOwned(groupId);
        RecipientImportJob j = mongo.findOne(Query.query(Criteria.where("_id").is(importId).and("groupId").is(groupId)), RecipientImportJob.class);
        if (j == null) throw ApiException.notFound("Import", importId);
        return j;
    }

    public List<RecipientImportJob> list(String groupId) {
        groupService.getOwned(groupId);
        return mongo.find(Query.query(Criteria.where("groupId").is(groupId)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(50), RecipientImportJob.class);
    }

    public InputStream errorReport(RecipientImportJob job) throws IOException {
        if (job.getErrorReportId() == null) throw ApiException.notFound("Error report", job.getId());
        GridFSFile f = gridFs.findOne(Query.query(Criteria.where("_id").is(new ObjectId(job.getErrorReportId()))));
        if (f == null) throw ApiException.notFound("Error report", job.getId());
        return gridFs.getResource(f).getInputStream();
    }

    @Scheduled(fixedDelayString = "${app.recovery.interval-ms}", initialDelay = 20_000)
    public void recoverImports() {
        Query q = Query.query(new Criteria().orOperator(
                Criteria.where("status").is(ImportStatus.UPLOADED).and("createdAt").lt(Instant.now().minusSeconds(30)),
                Criteria.where("status").is(ImportStatus.PROCESSING).and("lockedUntil").lt(Instant.now()))).limit(5);
        q.fields().include("_id");
        var stale = mongo.find(q, RecipientImportJob.class);
        if (!stale.isEmpty()) log.debug("Import recovery found {} pending/stale imports", stale.size());
        stale.forEach(j -> executor.execute(() -> tryProcess(j.getId())));
    }

    void tryProcess(String importId) {
        Instant now = Instant.now();
        RecipientImportJob job = mongo.findAndModify(
                Query.query(Criteria.where("_id").is(importId).orOperator(
                        Criteria.where("status").is(ImportStatus.UPLOADED),
                        Criteria.where("status").is(ImportStatus.PROCESSING).and("lockedUntil").lt(now))),
                new Update().set("status", ImportStatus.PROCESSING).set("lockedBy", INSTANCE)
                        .set("lockedUntil", now.plus(props.recovery().lockLease())).set("startedAt", now)
                        .set("totalRows", 0).set("importedRows", 0).set("updatedRows", 0).set("duplicateRows", 0).set("invalidRows", 0),
                FindAndModifyOptions.options().returnNew(true), RecipientImportJob.class);
        if (job == null) {
            log.debug("Import {} not claimable (already processing elsewhere or finished)", importId);
            return;
        }
        log.debug("Import {} claimed by instance={} group={} type={}", importId, INSTANCE, job.getGroupId(), job.getFileType());
        // Group ownership is checked via the security context in GroupService; run as the owner.
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new com.bulkEmail.security.AuthUser(job.getOwnerId(), null, Role.MAILER), null, List.of()));
        try {
            process(job);
        } catch (Exception e) {
            log.error("Import {} failed", importId, e);
            mongo.updateFirst(Query.query(Criteria.where("_id").is(importId)),
                    new Update().set("status", ImportStatus.FAILED).set("failureReason", truncate(e.getMessage())).set("completedAt", Instant.now()),
                    RecipientImportJob.class);
            audit.logAs(job.getOwnerId(), "RECIPIENT_IMPORT_FAILED", "GROUP", job.getGroupId(), Map.of("importId", importId));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void process(RecipientImportJob job) throws Exception {
        GridFSFile f = gridFs.findOne(Query.query(Criteria.where("_id").is(new ObjectId(job.getStorageId()))));
        if (f == null) throw new IllegalStateException("Uploaded file missing");
        int chunkSize = props.imports().chunkSize();
        long[] totals = new long[5]; // rows, imported, updated, dup, invalid
        List<RowError> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<ImportRow> chunk = new ArrayList<>(chunkSize);
        Consumer<ImportRow> sink = row -> {
            totals[0]++;
            if (totals[0] > props.imports().maxRows()) throw new IllegalStateException("Row limit exceeded: " + props.imports().maxRows());
            chunk.add(row);
            if (chunk.size() >= chunkSize) flush(job, chunk, seen, totals, errors);
        };
        try (InputStream in = gridFs.getResource(f).getInputStream()) {
            if ("CSV".equals(job.getFileType())) readCsv(in, job.getColumnMapping(), sink);
            else readXlsx(in, job.getColumnMapping(), sink);
        }
        flush(job, chunk, seen, totals, errors);

        String reportId = null;
        if (!errors.isEmpty()) reportId = storeReport(job, errors);
        ImportStatus status = (totals[3] + totals[4]) > 0 ? ImportStatus.COMPLETED_WITH_ERRORS : ImportStatus.COMPLETED;
        log.debug("Import {} finished status={} rows={} imported={} updated={} duplicates={} invalid={} errorReport={}", job.getId(),
                status, totals[0], totals[1], totals[2], totals[3], totals[4], reportId);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(job.getId())),
                new Update().set("status", status).set("completedAt", Instant.now()).set("errorReportId", reportId)
                        .set("totalRows", totals[0]).set("importedRows", totals[1]).set("updatedRows", totals[2])
                        .set("duplicateRows", totals[3]).set("invalidRows", totals[4]).unset("lockedBy").unset("lockedUntil"),
                RecipientImportJob.class);
        audit.logAs(job.getOwnerId(), "RECIPIENT_IMPORT_COMPLETED", "GROUP", job.getGroupId(),
                Map.of("importId", job.getId(), "rows", totals[0], "imported", totals[1], "duplicates", totals[3], "invalid", totals[4]));
    }

    private void flush(RecipientImportJob job, List<ImportRow> chunk, Set<String> seen, long[] totals, List<RowError> errors) {
        if (chunk.isEmpty()) return;
        BulkResult r = groupService.addChunk(job.getGroupId(), chunk, job.getDuplicatePolicy(), seen);
        totals[1] += r.added();
        totals[2] += r.updated();
        totals[3] += r.duplicates();
        totals[4] += r.invalid();
        if (errors.size() < MAX_REPORTED_ERRORS) errors.addAll(r.errors());
        log.debug("Import {} chunk flushed size={} -> added={} updated={} dup={} invalid={} (rows so far {})", job.getId(),
                chunk.size(), r.added(), r.updated(), r.duplicates(), r.invalid(), totals[0]);
        chunk.clear();
        mongo.updateFirst(Query.query(Criteria.where("_id").is(job.getId()).and("lockedBy").is(INSTANCE)),
                new Update().set("totalRows", totals[0]).set("importedRows", totals[1]).set("updatedRows", totals[2])
                        .set("duplicateRows", totals[3]).set("invalidRows", totals[4])
                        .set("lockedUntil", Instant.now().plus(props.recovery().lockLease())),
                RecipientImportJob.class);
    }

    record Columns(int email, int name, Map<Integer, String> attributes) {
    }

    static Columns resolveColumns(List<String> headers, Map<String, String> mapping) {
        String emailCol = mapping.getOrDefault("email", "email").trim().toLowerCase(Locale.ROOT);
        String nameCol = mapping.getOrDefault("name", "name").trim().toLowerCase(Locale.ROOT);
        int email = -1, name = -1;
        Map<Integer, String> attrs = new LinkedHashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            String h = headers.get(i) == null ? "" : headers.get(i).replace("\uFEFF", "").trim();
            String lower = h.toLowerCase(Locale.ROOT);
            if (lower.equals(emailCol) && email < 0) email = i;
            else if (lower.equals(nameCol) && name < 0) name = i;
            else if (!h.isEmpty() && h.matches("[A-Za-z][A-Za-z0-9_.]{0,63}")) attrs.put(i, h);
        }
        if (email < 0) throw new IllegalArgumentException("Mandatory email column '" + emailCol + "' not found in header");
        log.debug("Import columns resolved email={} name={} attributes={}", email, name, attrs);
        return new Columns(email, name, attrs);
    }

    private static ImportRow toRow(long rowNo, List<String> cells, Columns c) {
        String email = c.email() < cells.size() ? cells.get(c.email()) : null;
        String name = c.name() >= 0 && c.name() < cells.size() ? cells.get(c.name()) : null;
        Map<String, String> attrs = new HashMap<>();
        c.attributes().forEach((idx, key) -> {
            if (idx < cells.size() && cells.get(idx) != null && !cells.get(idx).isBlank()) attrs.put(key, truncate(cells.get(idx).trim()));
        });
        if (name != null && !name.isBlank()) attrs.putIfAbsent("name", name.trim());
        return new ImportRow(rowNo, email, name, attrs);
    }

    static void readCsv(InputStream in, Map<String, String> mapping, Consumer<ImportRow> sink) throws Exception {
        try (CSVReader reader = new CSVReaderBuilder(new InputStreamReader(in, StandardCharsets.UTF_8)).build()) {
            String[] header = reader.readNext();
            if (header == null) throw new IllegalArgumentException("CSV file is empty");
            Columns cols = resolveColumns(Arrays.asList(header), mapping);
            String[] line;
            long rowNo = 1;
            while ((line = reader.readNext()) != null) {
                rowNo++;
                if (line.length == 1 && line[0].isBlank()) continue;
                sink.accept(toRow(rowNo, Arrays.asList(line), cols));
            }
        }
    }

    static void readXlsx(InputStream in, Map<String, String> mapping, Consumer<ImportRow> sink) throws Exception {
        DataFormatter fmt = new DataFormatter();
        try (Workbook wb = StreamingReader.builder().rowCacheSize(200).bufferSize(8192).open(in)) {
            Sheet sheet = wb.getSheetAt(0);
            Columns cols = null;
            for (Row row : sheet) {
                List<String> cells = new ArrayList<>();
                int last = Math.max(row.getLastCellNum(), 0);
                for (int i = 0; i < last; i++) {
                    Cell cell = row.getCell(i);
                    cells.add(cell == null ? null : fmt.formatCellValue(cell));
                }
                if (cols == null) {
                    cols = resolveColumns(cells, mapping);
                    continue;
                }
                if (cells.stream().allMatch(s -> s == null || s.isBlank())) continue;
                sink.accept(toRow(row.getRowNum() + 1L, cells, cols));
            }
            if (cols == null) throw new IllegalArgumentException("Excel sheet is empty");
        }
    }

    private String storeReport(RecipientImportJob job, List<RowError> errors) throws IOException {
        log.debug("Storing error report for import {} with {} rows", job.getId(), errors.size());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (CSVWriter w = new CSVWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))) {
            w.writeNext(new String[]{"row", "email", "reason"});
            for (RowError e : errors) w.writeNext(new String[]{String.valueOf(e.row()), csvSafe(e.email()), e.reason()});
        }
        return gridFs.store(new ByteArrayInputStream(out.toByteArray()), "import-errors-" + job.getId() + ".csv", "text/csv",
                new org.bson.Document("purpose", "import-error-report")).toHexString();
    }

    /** Prevent CSV/formula injection when the report is opened in a spreadsheet. */
    private static String csvSafe(String v) {
        if (v == null) return "";
        return !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
    }

    private static String truncate(String s) {
        return s == null ? null : s.length() > 2000 ? s.substring(0, 2000) : s;
    }
}
