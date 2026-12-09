package com.reprise.importer.dto.response;

/**
 * What the confirm did. {@code skipped} counts rows dropped by a {@code SKIP} decision -- they are
 * reported rather than silently lost, because a user who asked to skip one exercise should still
 * see how much of their file that cost.
 */
public record ImportResultResponse(int created, int updated, int skipped) {}
