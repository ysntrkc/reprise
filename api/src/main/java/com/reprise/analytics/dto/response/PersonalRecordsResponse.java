package com.reprise.analytics.dto.response;

import java.util.List;

/**
 * No cursor: this returns one row per (exercise, record type) the caller has history for, bounded
 * by their exercise count rather than their session count, so pagination would be surface with no
 * pressure behind it.
 */
public record PersonalRecordsResponse(List<PersonalRecordResponse> items) {}
