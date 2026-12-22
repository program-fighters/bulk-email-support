package com.bulkEmail.common.enums;

/**
 * SKIP: keep existing recipient, count row as duplicate (default).
 * UPDATE: overwrite name/attributes of the existing recipient.
 * REJECT: treat duplicates as errors in the report.
 * Duplicates within the same file are always reported and only the first occurrence is used.
 */
public enum DuplicatePolicy {
    SKIP, UPDATE, REJECT
}