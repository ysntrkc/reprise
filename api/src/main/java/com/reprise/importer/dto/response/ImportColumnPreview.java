package com.reprise.importer.dto.response;

import java.util.List;

import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.swagger.v3.oas.annotations.media.Schema;

/** A generic CSV header in the file's spelling, with examples of the cells below it. */
public record ImportColumnPreview(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String header,
    @Size(max = 3) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> samples,
    @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(
            types = {"string", "null"},
            requiredMode = Schema.RequiredMode.REQUIRED)
        String mappedColumn) {}
