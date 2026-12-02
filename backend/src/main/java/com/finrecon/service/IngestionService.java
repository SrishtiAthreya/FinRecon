package com.finrecon.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.finrecon.config.AppProperties;
import com.finrecon.core.dedup.DuplicateScorer;
import com.finrecon.core.dedup.Fingerprinter;
import com.finrecon.core.ingest.FieldMapper;
import com.finrecon.core.ingest.RecordNormalizer;
import com.finrecon.core.model.CanonicalField;
import com.finrecon.core.model.NormalizeOptions;
import com.finrecon.core.model.NormalizedRecord;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.IngestionBatch;
import com.finrecon.domain.IngestionError;
import com.finrecon.domain.Organization;
import com.finrecon.domain.ReconException;
import com.finrecon.domain.ReconRules;
import com.finrecon.domain.TxnSource;
import com.finrecon.repo.BatchRepository;
import com.finrecon.repo.ExceptionRepository;
import com.finrecon.repo.IngestionErrorRepository;
import com.finrecon.repo.OrganizationRepository;
import com.finrecon.repo.TransactionRepository;
import com.finrecon.security.AuthUser;
import com.finrecon.storage.StorageService;
import com.finrecon.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Upload → detect → map → normalize → de-duplicate → categorise → store.
 *
 * <p>Reliability properties:
 * <ul>
 *   <li><b>Idempotent upload</b>: the SHA-256 of the file identifies it; uploading the same file again returns
 *       the existing batch instead of importing twice.</li>
 *   <li><b>Idempotent rows</b>: every row gets a multi-field fingerprint (see {@link Fingerprinter}) backed by a
 *       unique DB constraint, so overlapping statements never create duplicate transactions.</li>
 *   <li><b>All-or-nothing processing</b>: a batch is imported in one database transaction; on failure nothing
 *       is half-imported and the batch is marked FAILED with the reason.</li>
 *   <li><b>No silent drops</b>: every rejected row and skipped duplicate is recorded with its line number and
 *       reason; fuzzy duplicates are kept but flagged for review.</li>
 * </ul>
 */
@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);
    private static final int PREVIEW_ROWS = 15;
    private static final Set<Enums.BatchStatus> LIVE = EnumSet.of(Enums.BatchStatus.RECEIVED,
            Enums.BatchStatus.NEEDS_MAPPING, Enums.BatchStatus.PROCESSING, Enums.BatchStatus.COMPLETED);

    public record PreviewRow(int line, LocalDate date, BigDecimal amount, String direction, String currency,
                             String counterparty, String description, String reference, String invoiceNumber,
                             String error) {
    }

    public record BatchView(IngestionBatch batch, String sourceName, List<String> headers, Map<String, String> mapping,
                            Map<String, Double> confidence, List<String> missingFields,
                            List<Map<String, String>> sampleRows, List<PreviewRow> preview, List<String> warnings,
                            boolean duplicateFile) {
    }

    private final BatchRepository batches;
    private final IngestionErrorRepository errors;
    private final TransactionRepository txns;
    private final ExceptionRepository exceptions;
    private final OrganizationRepository orgs;
    private final SourceService sources;
    private final RulesService rules;
    private final PeriodService periods;
    private final LearningService learning;
    private final FileParsingService parser;
    private final StorageService storage;
    private final AuditService audit;
    private final Jsons json;
    private final TransactionTemplate tx;
    private final double autoProcessConfidence;

    public IngestionService(BatchRepository batches, IngestionErrorRepository errors, TransactionRepository txns,
                            ExceptionRepository exceptions, OrganizationRepository orgs, SourceService sources,
                            RulesService rules, PeriodService periods, LearningService learning,
                            FileParsingService parser, StorageService storage, AuditService audit, Jsons json,
                            PlatformTransactionManager tm, AppProperties props) {
        this.batches = batches;
        this.errors = errors;
        this.txns = txns;
        this.exceptions = exceptions;
        this.orgs = orgs;
        this.sources = sources;
        this.rules = rules;
        this.periods = periods;
        this.learning = learning;
        this.parser = parser;
        this.storage = storage;
        this.audit = audit;
        this.json = json;
        this.tx = new TransactionTemplate(tm);
        this.autoProcessConfidence = props.ingestion().autoProcessConfidence();
    }

    // ============================================================================================ upload

    public BatchView upload(AuthUser user, MultipartFile file, Long sourceId) {
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read upload");
        }
        if (bytes.length == 0) {
            throw ApiException.badRequest("File is empty");
        }
        String fileName = file.getOriginalFilename() == null ? "upload" : file.getOriginalFilename();
        String hash = Fingerprinter.sha256(bytes);

        List<IngestionBatch> existing = batches.findByOrgIdAndFileHashAndStatusIn(user.orgId(), hash, LIVE);
        if (!existing.isEmpty()) {
            return view(user.orgId(), existing.get(0), true);
        }
        Organization org = orgs.findById(user.orgId()).orElseThrow();
        FileParsingService.ParsedFile pf = parser.parse(fileName, bytes, org.isDayFirst());
        String storageKey = storage.put(user.orgId(), hash, fileName, bytes);

        IngestionBatch batch = tx.execute(status -> {
            TxnSource source = sourceId != null ? sources.get(user.orgId(), sourceId)
                    : sources.findOrCreateForType(user, pf.detection().type(), org.getBaseCurrency());
            IngestionBatch b = new IngestionBatch();
            b.setOrgId(user.orgId());
            b.setSourceId(source.getId());
            b.setFileName(fileName.length() > 255 ? fileName.substring(0, 255) : fileName);
            b.setFileHash(hash);
            b.setFileSize(bytes.length);
            b.setFileFormat(pf.format());
            b.setDetectedType(pf.detection().type());
            b.setDetectionConfidence(BigDecimal.valueOf(pf.detection().confidence()));
            b.setDetectionReason(truncate(pf.detection().reason(), 255));
            b.setStorageKey(storageKey);
            b.setHeadersJson(json.write(pf.table().headers()));
            b.setHeaderFingerprint(FieldMapper.headerFingerprint(pf.table().headers()));
            b.setTotalRows(pf.table().rows().size());
            b.setUploadedBy(user.userId());
            b.setCreatedAt(Instant.now());
            b.setMessage(pf.warnings().isEmpty() ? null : truncate(String.join("; ", pf.warnings()), 1000));

            Map<CanonicalField, String> mapping;
            double confidence;
            Enums.MappingOrigin origin;
            if (pf.fixedMapping() != null) {
                mapping = pf.fixedMapping();
                confidence = 1.0;
                origin = Enums.MappingOrigin.DOCUMENT;
            } else {
                var template = learning.templateFor(user.orgId(), b.getHeaderFingerprint(), pf.table().headers());
                if (template.isPresent()) {
                    mapping = template.get();
                    confidence = 1.0;
                    origin = Enums.MappingOrigin.TEMPLATE;
                } else {
                    FieldMapper.Suggestion s = FieldMapper.suggest(pf.table().headers(), learning.learnedSynonyms(user.orgId()));
                    mapping = s.mapping();
                    confidence = s.overallConfidence();
                    origin = Enums.MappingOrigin.AUTO;
                }
            }
            b.setMappingJson(json.write(LearningService.toStringMapping(mapping)));
            b.setMappingConfidence(BigDecimal.valueOf(confidence).setScale(2, RoundingMode.HALF_UP));
            b.setMappingOrigin(origin);
            b.setStatus(Enums.BatchStatus.RECEIVED);
            batches.save(b);
            audit.log(user, "FILE_UPLOADED", "Batch", b.getId(), AuditService.kv("file", b.getFileName(), "sha256", hash,
                    "format", pf.format().name(), "detectedType", pf.detection().type().name(),
                    "source", source.getName(), "rows", b.getTotalRows(), "mappingOrigin", origin.name()));
            return b;
        });

        Map<CanonicalField, String> mapping = mappingOf(batch);
        boolean complete = FieldMapper.missingFields(mapping).isEmpty();
        if (complete && batch.getMappingConfidence().doubleValue() >= autoProcessConfidence) {
            return process(user, batch.getId(), null, false);
        }
        tx.executeWithoutResult(s -> {
            IngestionBatch b = batches.findById(batch.getId()).orElseThrow();
            b.setStatus(Enums.BatchStatus.NEEDS_MAPPING);
        });
        return view(user.orgId(), batches.findById(batch.getId()).orElseThrow(), false);
    }

    // ============================================================================================ process

    /**
     * Imports the batch with the stored mapping, or with {@code mappingOverride} when the user corrected it.
     * A user-confirmed mapping is learned (template + header synonyms) when {@code saveTemplate} is true.
     */
    public BatchView process(AuthUser user, Long batchId, Map<String, String> mappingOverride, boolean saveTemplate) {
        try {
            tx.executeWithoutResult(status -> doProcess(user, batchId, mappingOverride, saveTemplate));
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Batch {} failed", batchId, e);
            tx.executeWithoutResult(status -> batches.findById(batchId).ifPresent(b -> {
                b.setStatus(Enums.BatchStatus.FAILED);
                b.setMessage(truncate("Import failed: " + e.getMessage(), 1000));
                audit.log(user, "IMPORT_FAILED", "Batch", batchId, AuditService.kv("error", truncate(e.getMessage(), 300)));
            }));
            throw new ApiException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "Import failed and was rolled back: " + e.getMessage());
        }
        return view(user.orgId(), batches.findById(batchId).orElseThrow(), false);
    }

    private void doProcess(AuthUser user, Long batchId, Map<String, String> mappingOverride, boolean saveTemplate) {
        IngestionBatch b = batches.findByIdAndOrgId(batchId, user.orgId()).orElseThrow(() -> ApiException.notFound("Batch"));
        if (b.getStatus() == Enums.BatchStatus.COMPLETED) {
            throw ApiException.conflict("Batch already imported");
        }
        if (b.getStatus() == Enums.BatchStatus.PROCESSING) {
            throw ApiException.conflict("Batch is already being processed");
        }
        Organization org = orgs.findById(user.orgId()).orElseThrow();
        TxnSource source = sources.get(user.orgId(), b.getSourceId());
        ReconRules r = rules.getOrCreate(user.orgId());
        List<String> headers = json.read(b.getHeadersJson(), new TypeReference<List<String>>() {
        });

        Map<CanonicalField, String> mapping = mappingOverride != null
                ? validateMapping(LearningService.toEnumMapping(mappingOverride), headers) : mappingOf(b);
        if (mappingOverride != null) {
            b.setMappingJson(json.write(LearningService.toStringMapping(mapping)));
            b.setMappingOrigin(Enums.MappingOrigin.USER);
            b.setMappingConfidence(BigDecimal.ONE.setScale(2));
        }
        List<String> missing = FieldMapper.missingFields(mapping);
        if (!missing.isEmpty()) {
            throw ApiException.badRequest("Mapping is incomplete; still needed: " + String.join(", ", missing));
        }
        b.setStatus(Enums.BatchStatus.PROCESSING);

        FileParsingService.ParsedFile pf = parser.parse(b.getFileName(), storage.get(b.getStorageKey()), org.isDayFirst());
        NormalizeOptions opts = new NormalizeOptions(org.isDayFirst(), source.getCurrency(), source.getSignConvention(),
                source.isInvertDirection());
        RecordNormalizer.BatchResult result = RecordNormalizer.normalizeAll(pf.table(), mapping, opts);

        List<IngestionError> issues = new ArrayList<>();
        for (RecordNormalizer.RowError e : result.errors()) {
            issues.add(issue(b.getId(), e.rowNumber(), Enums.RowIssueKind.ERROR, e.reason(), e.raw()));
        }

        // closed periods are frozen
        Set<String> closed = periods.closedAmong(user.orgId(),
                result.records().stream().map(NormalizedRecord::periodKey).collect(Collectors.toSet()));
        List<NormalizedRecord> accepted = new ArrayList<>();
        for (NormalizedRecord rec : result.records()) {
            if (closed.contains(rec.periodKey())) {
                issues.add(issue(b.getId(), rec.rowNumber(), Enums.RowIssueKind.ERROR,
                        "Accounting period " + rec.periodKey() + " is closed", rec.raw()));
            } else {
                accepted.add(rec);
            }
        }

        // exact duplicates: fingerprint already stored for this source
        List<String> fps = Fingerprinter.fingerprints(source.getId(), accepted);
        Map<String, FinTransaction> existing = new HashMap<>();
        for (List<String> chunk : chunks(fps, 500)) {
            for (FinTransaction t : txns.findByFingerprints(user.orgId(), source.getId(), chunk)) {
                existing.put(t.getFingerprint(), t);
            }
        }
        List<FinTransaction> fresh = new ArrayList<>();
        int duplicateRows = 0;
        Instant now = Instant.now();
        for (int i = 0; i < accepted.size(); i++) {
            NormalizedRecord rec = accepted.get(i);
            FinTransaction prior = existing.get(fps.get(i));
            if (prior != null) {
                duplicateRows++;
                issues.add(issue(b.getId(), rec.rowNumber(), Enums.RowIssueKind.DUPLICATE,
                        "Already imported as transaction #" + prior.getId() + " (batch #" + prior.getBatchId() + ")", rec.raw()));
                continue;
            }
            fresh.add(toEntity(user.orgId(), source.getId(), b.getId(), rec, fps.get(i), now));
        }

        learning.categorize(user.orgId(), fresh);
        txns.saveAll(fresh);
        int suspects = flagFuzzyDuplicates(user, source, b.getId(), fresh, r);
        errors.saveAll(issues);
        periods.ensureExists(user.orgId(), fresh.stream().map(FinTransaction::getPeriodKey).toList());

        BigDecimal inflow = BigDecimal.ZERO;
        BigDecimal outflow = BigDecimal.ZERO;
        for (FinTransaction t : fresh) {
            if (t.getDirection() == com.finrecon.core.model.Direction.INFLOW) {
                inflow = inflow.add(t.getAmount());
            } else {
                outflow = outflow.add(t.getAmount());
            }
        }
        b.setImportedRows(fresh.size());
        b.setDuplicateRows(duplicateRows);
        b.setSuspectRows(suspects);
        b.setErrorRows(issues.size() - duplicateRows);
        b.setTotalInflow(inflow);
        b.setTotalOutflow(outflow);
        b.setPeriodFrom(fresh.stream().map(FinTransaction::getTxnDate).min(Comparator.naturalOrder()).orElse(null));
        b.setPeriodTo(fresh.stream().map(FinTransaction::getTxnDate).max(Comparator.naturalOrder()).orElse(null));
        b.setStatus(Enums.BatchStatus.COMPLETED);
        b.setCompletedAt(Instant.now());

        boolean userConfirmed = b.getMappingOrigin() == Enums.MappingOrigin.USER;
        if (b.getMappingOrigin() != Enums.MappingOrigin.DOCUMENT && (saveTemplate || !userConfirmed)) {
            learning.rememberMapping(user.orgId(), source.getId(), b.getHeaderFingerprint(), headers, mapping, userConfirmed);
        }
        audit.log(user, "BATCH_IMPORTED", "Batch", b.getId(), AuditService.kv("imported", fresh.size(),
                "duplicatesSkipped", duplicateRows, "suspectedDuplicates", suspects, "rejected", b.getErrorRows(),
                "inflow", inflow, "outflow", outflow, "mapping", LearningService.toStringMapping(mapping)));
    }

    /**
     * Fuzzy duplicates within the same source but a different batch. Loaded once per batch for the whole date
     * range and indexed by (amount, direction) to avoid a query per row.
     */
    private int flagFuzzyDuplicates(AuthUser user, TxnSource source, Long batchId, List<FinTransaction> fresh, ReconRules r) {
        if (fresh.isEmpty()) {
            return 0;
        }
        int window = r.getDuplicateWindowDays();
        LocalDate min = fresh.stream().map(FinTransaction::getTxnDate).min(Comparator.naturalOrder()).orElseThrow();
        LocalDate max = fresh.stream().map(FinTransaction::getTxnDate).max(Comparator.naturalOrder()).orElseThrow();
        List<FinTransaction> others = txns.findForMatching(user.orgId(), source.getId(), min.minusDays(window),
                        max.plusDays(window), EnumSet.of(Enums.TxnStatus.UNRECONCILED, Enums.TxnStatus.IN_REVIEW,
                                Enums.TxnStatus.MATCHED, Enums.TxnStatus.DUPLICATE_SUSPECT))
                .stream().filter(t -> !t.getBatchId().equals(batchId)).toList();
        Map<String, List<FinTransaction>> index = new HashMap<>();
        for (FinTransaction t : others) {
            index.computeIfAbsent(t.getAmount().stripTrailingZeros().toPlainString() + t.getDirection(), k -> new ArrayList<>()).add(t);
        }
        int suspects = 0;
        double threshold = r.getDuplicateThreshold().doubleValue();
        for (FinTransaction t : fresh) {
            List<FinTransaction> cands = index.getOrDefault(t.getAmount().stripTrailingZeros().toPlainString() + t.getDirection(), List.of());
            FinTransaction best = null;
            DuplicateScorer.Verdict bestVerdict = null;
            for (FinTransaction c : cands) {
                DuplicateScorer.Verdict v = DuplicateScorer.score(candidate(t), candidate(c), window);
                if (bestVerdict == null || v.score() > bestVerdict.score()) {
                    best = c;
                    bestVerdict = v;
                }
            }
            if (best != null && bestVerdict.score() >= threshold) {
                suspects++;
                t.setStatus(Enums.TxnStatus.DUPLICATE_SUSPECT);
                t.setDuplicateOfId(best.getId());
                t.setDuplicateScore(BigDecimal.valueOf(bestVerdict.score()));
                ReconException e = new ReconException();
                e.setOrgId(user.orgId());
                e.setType(Enums.ExceptionType.POSSIBLE_DUPLICATE);
                e.setSeverity(t.getAmount().compareTo(r.getHighValueThreshold()) >= 0 ? Enums.Severity.HIGH : Enums.Severity.MEDIUM);
                e.setStatus(Enums.ExceptionStatus.OPEN);
                e.setTransactionId(t.getId());
                e.setAmount(t.getAmount());
                e.setPeriodKey(t.getPeriodKey());
                e.setDetails(truncate("Possible duplicate of transaction #" + best.getId() + " (score "
                        + Math.round(bestVerdict.score() * 100) + "%): " + String.join(", ", bestVerdict.reasons()), 1000));
                e.setCreatedAt(Instant.now());
                exceptions.save(e);
            }
        }
        return suspects;
    }

    private static DuplicateScorer.Candidate candidate(FinTransaction t) {
        return new DuplicateScorer.Candidate(t.getId(), t.getTxnDate(), t.getAmount(), t.getDirection(), t.getCurrency(),
                t.getReference(), t.getNormCounterparty(), t.getNormDescription(), tokens(t.getRefTokens()));
    }

    public static Set<String> tokens(String s) {
        if (s == null || s.isBlank()) {
            return Set.of();
        }
        return new java.util.HashSet<>(java.util.Arrays.asList(s.trim().split("\\s+")));
    }

    // ============================================================================================ views

    @Transactional(readOnly = true)
    public Page<IngestionBatch> list(Long orgId, int page, int size) {
        return batches.findByOrgIdOrderByCreatedAtDesc(orgId, PageRequest.of(page, Math.min(size, 100)));
    }

    @Transactional(readOnly = true)
    public BatchView get(Long orgId, Long batchId) {
        return view(orgId, batches.findByIdAndOrgId(batchId, orgId).orElseThrow(() -> ApiException.notFound("Batch")), false);
    }

    @Transactional(readOnly = true)
    public List<IngestionError> issues(Long orgId, Long batchId) {
        batches.findByIdAndOrgId(batchId, orgId).orElseThrow(() -> ApiException.notFound("Batch"));
        return errors.findByBatchIdOrderByLineNoAsc(batchId);
    }

    /** Dry-run normalization with a candidate mapping, so the user sees the effect before importing. */
    @Transactional(readOnly = true)
    public List<PreviewRow> preview(Long orgId, Long batchId, Map<String, String> mapping) {
        IngestionBatch b = batches.findByIdAndOrgId(batchId, orgId).orElseThrow(() -> ApiException.notFound("Batch"));
        List<String> headers = json.read(b.getHeadersJson(), new TypeReference<List<String>>() {
        });
        return previewRows(orgId, b, validateMapping(LearningService.toEnumMapping(mapping), headers));
    }

    private BatchView view(Long orgId, IngestionBatch b, boolean duplicateFile) {
        TxnSource source = sources.get(orgId, b.getSourceId());
        List<String> headers = json.read(b.getHeadersJson(), new TypeReference<List<String>>() {
        });
        Map<CanonicalField, String> mapping = mappingOf(b);
        Map<String, Double> confidence = new LinkedHashMap<>();
        List<Map<String, String>> sample = List.of();
        List<PreviewRow> preview = List.of();
        List<String> warnings = new ArrayList<>();
        if (b.getMessage() != null && b.getStatus() != Enums.BatchStatus.FAILED) {
            warnings.add(b.getMessage());
        }
        if (b.getStatus() == Enums.BatchStatus.NEEDS_MAPPING || b.getStatus() == Enums.BatchStatus.RECEIVED) {
            FieldMapper.Suggestion s = FieldMapper.suggest(headers, learning.learnedSynonyms(orgId));
            s.confidence().forEach((k, v) -> confidence.put(k.name(), Math.round(v * 100) / 100.0));
            Organization org = orgs.findById(orgId).orElseThrow();
            FileParsingService.ParsedFile pf = parser.parse(b.getFileName(), storage.get(b.getStorageKey()), org.isDayFirst());
            sample = pf.table().rows().stream().limit(5).toList();
            preview = previewRows(orgId, b, mapping);
        }
        if (duplicateFile) {
            warnings.add("This exact file was already uploaded (batch #" + b.getId() + "); nothing was imported again.");
        }
        return new BatchView(b, source.getName(), headers, LearningService.toStringMapping(mapping), confidence,
                FieldMapper.missingFields(mapping), sample, preview, warnings, duplicateFile);
    }

    private List<PreviewRow> previewRows(Long orgId, IngestionBatch b, Map<CanonicalField, String> mapping) {
        Organization org = orgs.findById(orgId).orElseThrow();
        TxnSource source = sources.get(orgId, b.getSourceId());
        FileParsingService.ParsedFile pf = parser.parse(b.getFileName(), storage.get(b.getStorageKey()), org.isDayFirst());
        NormalizeOptions opts = new NormalizeOptions(org.isDayFirst(), source.getCurrency(), source.getSignConvention(),
                source.isInvertDirection());
        String dateCol = mapping.get(CanonicalField.TXN_DATE);
        List<String> dates = dateCol == null ? List.of()
                : pf.table().rows().stream().map(row -> row.get(dateCol)).toList();
        boolean dayFirst = com.finrecon.core.normalize.DateParser.detectDayFirst(dates, org.isDayFirst());
        List<PreviewRow> out = new ArrayList<>();
        for (int i = 0; i < pf.table().rows().size() && out.size() < PREVIEW_ROWS; i++) {
            RecordNormalizer.RowResult rr = RecordNormalizer.normalize(pf.table().rows().get(i),
                    pf.table().dataRowNumber(i), mapping, opts, dayFirst);
            if (rr.ok()) {
                NormalizedRecord n = rr.record();
                out.add(new PreviewRow(n.rowNumber(), n.txnDate(), n.amount(), n.direction().name(), n.currency(),
                        n.normalizedCounterparty(), n.description(), n.reference(), n.invoiceNumber(), null));
            } else if (rr.error() != null) {
                out.add(new PreviewRow(pf.table().dataRowNumber(i), null, null, null, null, null, null, null, null, rr.error()));
            }
        }
        return out;
    }

    // ============================================================================================ helpers

    private Map<CanonicalField, String> mappingOf(IngestionBatch b) {
        return LearningService.toEnumMapping(json.read(b.getMappingJson(), new TypeReference<Map<String, String>>() {
        }));
    }

    private static Map<CanonicalField, String> validateMapping(Map<CanonicalField, String> mapping, List<String> headers) {
        for (Map.Entry<CanonicalField, String> e : mapping.entrySet()) {
            if (!headers.contains(e.getValue())) {
                throw ApiException.badRequest("Column '" + e.getValue() + "' mapped to " + e.getKey() + " is not in the file");
            }
        }
        return mapping;
    }

    private FinTransaction toEntity(Long orgId, Long sourceId, Long batchId, NormalizedRecord r, String fp, Instant now) {
        FinTransaction t = new FinTransaction();
        t.setOrgId(orgId);
        t.setSourceId(sourceId);
        t.setBatchId(batchId);
        t.setTxnDate(r.txnDate());
        t.setValueDate(r.valueDate());
        t.setPeriodKey(r.periodKey());
        t.setAmount(r.amount());
        t.setDirection(r.direction());
        t.setCurrency(r.currency());
        t.setDescription(truncate(r.description(), 500));
        t.setNormDescription(truncate(r.normalizedDescription(), 500));
        t.setCounterparty(truncate(r.counterparty(), 255));
        t.setNormCounterparty(truncate(r.normalizedCounterparty(), 255));
        t.setReference(truncate(r.reference(), 120));
        t.setInvoiceNumber(truncate(r.invoiceNumber(), 80));
        t.setAccountRef(truncate(r.account(), 80));
        t.setCategory(truncate(r.category(), 80));
        t.setRefTokens(truncate(String.join(" ", r.referenceTokens()), 500));
        t.setFingerprint(fp);
        t.setStatus(Enums.TxnStatus.UNRECONCILED);
        t.setLineNo(r.rowNumber());
        t.setRawData(json.write(r.raw()));
        t.setCreatedAt(now);
        return t;
    }

    private IngestionError issue(Long batchId, int line, Enums.RowIssueKind kind, String reason, Map<String, String> raw) {
        IngestionError e = new IngestionError();
        e.setBatchId(batchId);
        e.setLineNo(line);
        e.setKind(kind);
        e.setReason(truncate(reason, 500));
        e.setRawData(raw == null ? null : json.write(raw));
        return e;
    }

    static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static <T> List<List<T>> chunks(Collection<T> items, int size) {
        List<List<T>> out = new ArrayList<>();
        List<T> current = new ArrayList<>();
        for (T t : items) {
            current.add(t);
            if (current.size() == size) {
                out.add(current);
                current = new ArrayList<>();
            }
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }
}
