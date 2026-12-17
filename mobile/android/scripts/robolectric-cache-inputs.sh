#!/usr/bin/env bash
# What the CI cache of Robolectric's android-all jars is keyed on, and which tests fetch them.
# Prints `key=value` lines, ready for $GITHUB_OUTPUT; run by the `android` and `warm-caches` jobs
# in .github/workflows/ci.yml, so both compute the same key from the same tree.
#
#   version  Robolectric's version from gradle/libs.versions.toml; it fixes which jar build each
#            SDK level resolves to (the `-i7` in `android-all-instrumented-36-robolectric-…-i7`).
#   sdks     every SDK level the tests run on, sorted and dash-joined: the default in
#            robolectric.properties plus each `@Config(sdk = [...])` override.
#   classes  the test classes that carry such an override, so the warm-up runs the few tests that
#            reach every level besides the default rather than the whole suite.
#   key      the cache key: the two above, in the open, so a cache list reads at a glance.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$(sed -nE 's/^robolectric = "([^"]+)".*/\1/p' gradle/libs.versions.toml)
default=$(sed -nE 's/^sdk=([0-9]+).*/\1/p' app/src/test/resources/robolectric.properties)
files=$(grep -rlE 'sdk = \[[0-9, ]+\]' app/src/test/kotlin | sort || true)
overrides=$(
  # shellcheck disable=SC2086 -- file names, no spaces
  [ -z "${files}" ] || grep -hoE 'sdk = \[[0-9, ]+\]' ${files} | grep -oE '[0-9]+'
)
sdks=$(printf '%s\n' "${default}" "${overrides}" | grep -E '^[0-9]+$' | sort -un | paste -sd- -)
classes=$(
  for f in ${files}; do
    f=${f#app/src/test/kotlin/}
    f=${f%.kt}
    echo "${f//\//.}"
  done | paste -sd' ' -
)

if [ -z "${version}" ] || [ -z "${default}" ] || [ -z "${sdks}" ]; then
  echo "Could not read the Robolectric version or SDK levels." >&2
  exit 1
fi

printf 'version=%s\nsdks=%s\nclasses=%s\nkey=robolectric-%s-sdk%s\n' \
  "${version}" "${sdks}" "${classes}" "${version}" "${sdks}"
