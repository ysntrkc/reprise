package com.reprise.importer.dto.request;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * The caller's answer for one unresolved name, exactly as the preview asked it.
 *
 * <p>{@code exerciseId} is required for {@link NameAction#LINK} and meaningless for the other two;
 * the service refuses a LINK without one rather than silently creating something.
 */
public record NameDecision(@NotBlank String name, @NotNull NameAction action, UUID exerciseId) {}
