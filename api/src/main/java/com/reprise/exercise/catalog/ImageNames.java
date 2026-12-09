package com.reprise.exercise.catalog;

import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Pattern;

/** The one gate every image name passes before it becomes a URL or a path. */
final class ImageNames {

  /** Every name free-exercise-db published on 2026-09-29 matches; see ImageNamesTest. */
  static final Pattern ALLOWED = Pattern.compile("^[A-Za-z0-9_\\-]+/[0-9]+\\.(jpg|jpeg|png|gif)$");

  private ImageNames() {}

  static boolean isAllowed(String name) {
    return name != null && ALLOWED.matcher(name).matches();
  }

  /** The target under {@code root}, or empty when the name is not allowed or would escape it. */
  static Optional<Path> resolve(Path root, String name) {
    if (!isAllowed(name)) {
      return Optional.empty();
    }
    Path base = root.toAbsolutePath().normalize();
    Path target = base.resolve(name).normalize();
    return target.startsWith(base) ? Optional.of(target) : Optional.empty();
  }
}
