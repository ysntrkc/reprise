package com.reprise.exercise;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * Which catalogue images should be on disk, for {@code com.reprise.exercise.catalog}'s image
 * mirror. Public for that cross-package caller alone, as {@link CatalogImportService} is; the
 * repository behind it stays package-private.
 */
@Service
@RequiredArgsConstructor
public class CatalogueImageNames {

  private final CatalogueImageNameRepository repository;

  /** Distinct names of live free-exercise-db rows, sorted; wger and custom rows never appear. */
  @Transactional(readOnly = true)
  public List<String> liveImagePaths() {
    return repository.findLiveCatalogueImagePaths();
  }
}
