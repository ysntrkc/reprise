package com.reprise.analytics.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.reprise.analytics.RecordType;

/** One derived record. {@code producingSet} is null only for {@code MAX_VOLUME}. */
public record PersonalRecordResponse(
    UUID exerciseId,
    String exerciseName,
    RecordType recordType,
    BigDecimal value,
    String unit,
    LocalDate achievedOn,
    UUID sessionId,
    ProducingSet producingSet) {}
