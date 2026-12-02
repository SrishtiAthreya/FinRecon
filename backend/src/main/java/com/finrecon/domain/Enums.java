package com.finrecon.domain;

/** Domain enums kept together so the state machine of each entity is easy to read in one place. */
public final class Enums {

    private Enums() {
    }

    public enum Role { ADMIN, ANALYST, VIEWER }

    /** RECEIVED -> (NEEDS_MAPPING ->) PROCESSING -> COMPLETED | FAILED */
    public enum BatchStatus { RECEIVED, NEEDS_MAPPING, PROCESSING, COMPLETED, FAILED }

    public enum MappingOrigin { TEMPLATE, AUTO, USER, DOCUMENT }

    /** Row-level outcome recorded in ingestion_errors: rejected (bad data) or skipped as an exact duplicate. */
    public enum RowIssueKind { ERROR, DUPLICATE }

    /**
     * UNRECONCILED -> IN_REVIEW (suggested match) -> MATCHED; DUPLICATE_SUSPECT until a reviewer decides;
     * EXCLUDED is terminal (confirmed duplicate or deliberately ignored).
     */
    public enum TxnStatus { UNRECONCILED, IN_REVIEW, MATCHED, DUPLICATE_SUSPECT, EXCLUDED }

    public enum CategorySource { IMPORTED, RULE, LEARNED, MANUAL }

    public enum PeriodStatus { OPEN, CLOSED }

    public enum RunStatus { RUNNING, COMPLETED, FAILED, SUPERSEDED }

    public enum MatchType { ONE_TO_ONE, ONE_TO_MANY, MANY_TO_ONE, MANUAL }

    /** AUTO and SUGGESTED come from the engine; CONFIRMED/REJECTED are human decisions. */
    public enum MatchStatus { AUTO, SUGGESTED, CONFIRMED, REJECTED }

    public enum ExceptionType {
        MISSING_IN_B, MISSING_IN_A, AMOUNT_MISMATCH, MATCH_REVIEW, POSSIBLE_DUPLICATE, AMOUNT_VARIANCE
    }

    public enum Severity { LOW, MEDIUM, HIGH }

    public enum ExceptionStatus { OPEN, IN_PROGRESS, RESOLVED, SUPERSEDED }

    public enum Resolution {
        MATCHED_MANUALLY, ACCEPTED_VARIANCE, WRITTEN_OFF, TIMING_DIFFERENCE, CONFIRMED_DUPLICATE, NOT_DUPLICATE,
        CORRECTED_AT_SOURCE, OTHER
    }
}
