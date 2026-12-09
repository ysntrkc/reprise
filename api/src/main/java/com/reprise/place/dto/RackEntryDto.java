package com.reprise.place.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One equipment entry at a place, as stored in {@code places.equipment} and carried on the wire.
 *
 * <p><b>The server validates this shape and never interprets it.</b> No Java code computes a
 * ladder, a smallest jump or a reachable weight — that lives in the clients by design, and this
 * record exists so a malformed push is refused at the boundary rather than reaching a client that
 * would have to defend against it anyway. See the schema document's {@code places} section.
 *
 * <p>{@code kind} and {@code mode} are validated as patterns rather than enums deliberately: a
 * bundle newer than the server may describe an equipment kind this server has never heard of, and
 * refusing to store it would make the server the thing that has to be deployed first. The pattern
 * bounds the value to something safe to persist; meaning is the client's.
 *
 * <p><b>An entry is valid in exactly one of two forms</b> (sub-project 46, D2). The <i>legacy</i>
 * form has no {@code unit} and reads as kilograms: {@code baseKg}, {@code stepKg}, {@code minKg},
 * {@code maxKg} and plate {@code sizeKg}, never rewritten. The <i>native</i> form names its {@code
 * unit} ({@code kg} or {@code lb}) and carries the same quantities in that unit under unit-free
 * names: {@code base}, {@code step}, {@code min}, {@code max} and plate {@code size}; {@code
 * additions} and {@code exclusions} are in the entry's own unit too (they are unit-free names
 * already). Mixing the two on one entry is refused, so an older client that only reads the legacy
 * names can never see half of a native entry. Neither form is converted here.
 */
@Schema(
    description =
        "Legacy kg or native kg/lb hardware. Native entries allow at most 12 distinct plate sizes, numbers up to 100000 and counts up to 100. Clients add at most one entry per kind; stored cross-unit entries remain preserved. There is no equipment-array cap.")
public record RackEntryDto(
    @NotNull @Pattern(regexp = "[A-Z_]{1,32}") String kind,
    @NotNull @Pattern(regexp = "PLENTIFUL|COUNT|RANGE") String mode,
    @PositiveOrZero BigDecimal baseKg,
    @NotNull @Positive Integer implementCount,
    @Positive BigDecimal stepKg,
    @PositiveOrZero BigDecimal minKg,
    @Positive BigDecimal maxKg,
    @Valid List<Plate> plates,
    List<@Positive BigDecimal> additions,
    List<@Positive BigDecimal> exclusions,
    @Pattern(regexp = "kg|lb") String unit,
    @PositiveOrZero BigDecimal base,
    @Positive BigDecimal step,
    @PositiveOrZero BigDecimal min,
    @Positive BigDecimal max) {

  @JsonIgnore
  @Schema(hidden = true)
  @AssertTrue(message = "must be either a legacy kilogram entry or a native entry with a unit")
  public boolean isValidForm() {
    return unit == null ? legacyForm() : nativeForm();
  }

  /** Native entries only: at most 12 distinct plate sizes, every number at most 100000. */
  @JsonIgnore
  @Schema(hidden = true)
  @AssertTrue(
      message = "a native entry allows at most 12 distinct plate sizes and numbers up to 100000")
  public boolean isWithinNativeLimits() {
    return unit == null || NativeRackLimits.withinLimits(this);
  }

  /** Pound entries only: loads on the 0.1 lb grid, plate sizes on the 0.05 lb grid. */
  @JsonIgnore
  @Schema(hidden = true)
  @AssertTrue(
      message = "a pound entry needs loads in steps of 0.1 lb and plate sizes in steps of 0.05 lb")
  public boolean isOnPoundGrid() {
    return !"lb".equals(unit) || NativeRackLimits.onPoundGrid(this);
  }

  private boolean legacyForm() {
    boolean nativeNumbers = base != null || step != null || min != null || max != null;
    return baseKg != null && !nativeNumbers && platesAll(true);
  }

  private boolean nativeForm() {
    boolean legacyNumbers = baseKg != null || stepKg != null || minKg != null || maxKg != null;
    return base != null && !legacyNumbers && platesAll(false);
  }

  private boolean platesAll(boolean legacy) {
    return plates == null
        || plates.stream().allMatch(p -> p == null || (legacy ? p.isLegacy() : p.isNativeSize()));
  }

  /**
   * One plate size and how many of them the place owns **in total, across every implement**. A
   * legacy plate carries {@code sizeKg}; a plate of a native entry carries {@code size} in the
   * entry's unit.
   *
   * <p>{@code count} is capped at 100, mirroring the parse-boundary cap in {@code
   * web/src/features/equipment/model.ts} — the client silently drops a count above that, so the
   * server must refuse one rather than accept a row the client can never fully honour.
   */
  public record Plate(
      @Positive BigDecimal sizeKg,
      @Positive BigDecimal size,
      @NotNull @PositiveOrZero @Max(100) Integer count) {

    @JsonIgnore
    @Schema(hidden = true)
    boolean isLegacy() {
      return sizeKg != null && size == null;
    }

    @JsonIgnore
    @Schema(hidden = true)
    boolean isNativeSize() {
      return size != null && sizeKg == null;
    }
  }
}
