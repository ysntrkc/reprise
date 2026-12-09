package com.reprise.measurement.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.groups.Default;

/**
 * One request shape for both {@code POST /api/v1/body-measurements} and the full replacement {@code
 * PUT /api/v1/body-measurements/{id}}.
 *
 * <p><b>{@code id} is required only in the {@link Create} group.</b> A create carries its
 * client-generated UUIDv7 in the body, as every resource here does, so a retried {@code POST} names
 * the same row. Measurements are never created offline or synced — the client refuses the write
 * with no connection, and there is no outbox entry or change-feed type for them. A {@code PUT}
 * already takes identity from its path, so requiring the field there would make the client repeat
 * itself and give the two sources a chance to disagree. {@code Create} extends {@link Default} so
 * that validating against it still runs every unqualified constraint below — annotate the create
 * parameter with that one group and nothing else is lost.
 *
 * <p><b>Every numeric field carries {@link Digits} as well as its range.</b> The range alone stops
 * an implausible value; {@code @Digits} stops a plausible one PostgreSQL would silently round.
 * {@code weight_kg} is {@code numeric(5,2)}, {@code body_fat_percent} is {@code numeric(4,1)} and
 * the six circumferences are {@code numeric(5,1)} (V5), so a third decimal on a weight or a second
 * on any other value has nowhere to land and must be refused at the boundary rather than truncated
 * after it. The circumferences declare {@code integer = 3} rather than the column's 4: the range
 * already caps them at 300, and claiming a fourth integer digit would advertise a value the same
 * annotation set refuses.
 *
 * <p>The two rules that cannot be expressed per field — a future {@code measuredOn} and a row with
 * a note but no measurement — live in {@link ValidBodyMeasurement} on the type.
 */
@ValidBodyMeasurement
public record SaveBodyMeasurementRequest(
    @NotNull(groups = Create.class) UUID id,
    @NotNull LocalDate measuredOn,
    @DecimalMin("20") @DecimalMax("500") @Digits(integer = 3, fraction = 2) BigDecimal weightKg,
    @DecimalMin("1") @DecimalMax("75") @Digits(integer = 3, fraction = 1) BigDecimal bodyFatPercent,
    @DecimalMin("10") @DecimalMax("300") @Digits(integer = 3, fraction = 1) BigDecimal waistCm,
    @DecimalMin("10") @DecimalMax("300") @Digits(integer = 3, fraction = 1) BigDecimal chestCm,
    @DecimalMin("10") @DecimalMax("300") @Digits(integer = 3, fraction = 1) BigDecimal hipCm,
    @DecimalMin("10") @DecimalMax("300") @Digits(integer = 3, fraction = 1) BigDecimal armCm,
    @DecimalMin("10") @DecimalMax("300") @Digits(integer = 3, fraction = 1) BigDecimal thighCm,
    @DecimalMin("10") @DecimalMax("300") @Digits(integer = 3, fraction = 1) BigDecimal neckCm,
    @Size(max = 1000) String note) {

  /** Validation group for creation, where the client-supplied id is mandatory. */
  public interface Create extends Default {}

  /** Whether the request carries at least one of the eight measured values. */
  boolean hasMeasuredValue() {
    return weightKg != null
        || bodyFatPercent != null
        || waistCm != null
        || chestCm != null
        || hipCm != null
        || armCm != null
        || thighCm != null
        || neckCm != null;
  }
}
