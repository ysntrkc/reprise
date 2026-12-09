package com.reprise.importer;

import java.util.UUID;

import com.reprise.session.dto.response.SessionExportRow;

/**
 * One row with its exercise question already answered: {@code exerciseId} is the catalogue row this
 * set belongs to, or null when the exercise is carried by name alone.
 *
 * <p>The answer is computed once, in the service, rather than re-derived while building requests --
 * a row's own {@code exerciseId} is only usable if the caller may reference it, and a decision may
 * have replaced it with another.
 */
record ResolvedRow(SessionExportRow row, UUID exerciseId) {}
