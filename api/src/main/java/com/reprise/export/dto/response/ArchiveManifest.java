package com.reprise.export.dto.response;

import java.time.Instant;
import java.util.List;

public record ArchiveManifest(int schemaVersion, Instant exportedAt, List<String> files) {

  public static final int CURRENT_SCHEMA_VERSION = 1;
}
