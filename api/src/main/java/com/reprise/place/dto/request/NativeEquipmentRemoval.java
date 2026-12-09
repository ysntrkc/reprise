package com.reprise.place.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** A write-only native rack identity; concurrency uses the enclosing place version. */
public record NativeEquipmentRemoval(
    @NotNull @Pattern(regexp = "[A-Z_]{1,32}") String kind,
    @NotNull @Pattern(regexp = "kg|lb") String unit) {}
