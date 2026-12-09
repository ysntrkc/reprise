package com.reprise.notification;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The body of {@code POST} and {@code PATCH}. A create needs {@code daysOfWeek}, {@code timeOfDay}
 * and {@code timeZone} ({@code enabled} defaults to true); a patch changes only the fields it
 * sends. Both are enforced in {@link ReminderService}, because the same record serves both and a
 * field that is optional on one cannot carry {@code @NotNull} for the other.
 *
 * @param daysOfWeek 1 = Monday to 7 = Sunday; duplicates collapse
 * @param timeOfDay local wall-clock time, {@code HH:mm}
 * @param timeZone an IANA zone id such as {@code Europe/Istanbul}
 */
record ReminderRequest(
    @Size(min = 1, max = 7) List<@NotNull @Min(1) @Max(7) Integer> daysOfWeek,
    @Pattern(regexp = "([01][0-9]|2[0-3]):[0-5][0-9]") @Schema(example = "18:00") String timeOfDay,
    @Size(min = 1, max = 64) String timeZone,
    Boolean enabled) {}
