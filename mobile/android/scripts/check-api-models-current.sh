#!/usr/bin/env bash
# Regenerates the API models from docs/openapi.json and fails when the committed copy differs.
# Run it after any change to docs/openapi.json: `scripts/check-api-models-current.sh`.
set -euo pipefail
cd "$(dirname "$0")/.."

models=core/src/commonMain/kotlin/com/reprise/core/api/model
rm -rf "${models}"
./gradlew --quiet :core:openApiGenerate

if [ -n "$(git status --porcelain -- "${models}")" ]; then
  git status --short -- "${models}"
  echo "The Android API models are stale. Run :core:openApiGenerate and commit the result." >&2
  exit 1
fi
echo "Android API models are current."
