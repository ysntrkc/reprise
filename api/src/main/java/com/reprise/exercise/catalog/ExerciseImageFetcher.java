package com.reprise.exercise.catalog;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Downloads one catalogue image. Two failure kinds, handled differently by the mirror: a remote
 * problem (not found, wrong type, too large, network) throws {@link ImageFetchException} and skips
 * just that file; a local write failure surfaces as the {@link IOException} it is and stops the
 * run, because a full or read-only volume would fail every remaining file too.
 */
interface ExerciseImageFetcher {

  /**
   * Writes the image called {@code name} to {@code target} and returns its size in bytes.
   *
   * @throws ImageFetchException for any remote failure
   * @throws IOException when writing {@code target} fails
   */
  long fetch(String name, Path target) throws IOException;
}
